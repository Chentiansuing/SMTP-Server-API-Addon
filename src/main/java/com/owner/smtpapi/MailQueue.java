package com.owner.smtpapi;

import com.owner.smtpapi.json.MiniJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 1.1-beta1 —— 持久化发送队列 + 历史记录 + 智能失败重试。
 *
 * <p>后台单守护线程消费队列；失败按指数退避重试（maxRetries 次）；
 * 永久 5xx（535 认证失败 / 550 收件人拒绝等）默认不浪费重试次数。
 * 队列与历史落盘到 config/smtp-queue.json 与 config/smtp-history.json，
 * 使用严格 JSON（MiniJson）与原子写，完整保存 To/Cc/Bcc/HTML/优先级/附件，
 * 重启后未发送邮件无损续发。</p>
 *
 * <p>零外部依赖：凭据/密码绝不落盘。</p>
 *
 * @since 1.1-alpha2
 */
public final class MailQueue {

    private static final Path HISTORY_PATH = Paths.get("config", "smtp-history.json");
    private static final Path QUEUE_PATH = Paths.get("config", "smtp-queue.json");

    private final Deque<SendRecord> queue = new ArrayDeque<>();
    private final List<SendRecord> history = Collections.synchronizedList(new ArrayList<>());
    private final AtomicBoolean running = new AtomicBoolean(false);
    private Thread worker;
    private volatile long lastSendAt = 0;

    /** 入队：返回一个 SendRecord 供调用方追踪。 */
    public SendRecord enqueue(MailMessage msg) {
        return enqueue(msg, null);
    }

    /** 入队并注册终态回调（成功、永久失败或重试耗尽时各调用一次）。 */
    public SendRecord enqueue(MailMessage msg, SmtpApi.ResultCallback cb) {
        if (msg == null) msg = new MailMessage();
        if (msg.getAllRecipients().isEmpty()) msg.to(SmtpConfig.recipient);
        SendRecord rec = new SendRecord(String.join(",", msg.getTo()), msg.getSubject(), msg);
        rec.callback = cb;
        synchronized (queue) {
            // Beta 1: 防止同一 ID 被重复入队（例如重复 loadQueue 或恢复竞争）
            for (SendRecord existing : queue) {
                if (existing.id.equals(rec.id)) return existing;
            }
            queue.addLast(rec);
        }
        saveQueue();
        ensureWorker();
        return rec;
    }

    /** 启动后台 worker（幂等）。 */
    public void ensureWorker() {
        if (running.compareAndSet(false, true)) {
            worker = new Thread(this::loop, "SMTP-API-Queue");
            worker.setDaemon(true);
            worker.start();
        }
    }

    private void loop() {
        while (running.get()) {
            SendRecord rec = null;
            synchronized (queue) {
                if (!queue.isEmpty()) rec = queue.peekFirst();
            }
            if (rec == null) {
                sleep(200); // 空闲轮询
                continue;
            }
            long delay = backoffDelay(rec.attempts);
            if (rec.lastAttemptAt > 0 && System.currentTimeMillis() - rec.lastAttemptAt < delay) {
                sleep(200);
                continue;
            }
            long since = System.currentTimeMillis() - lastSendAt;
            if (since < SmtpConfig.queueCooldownMs) {
                sleep(Math.max(100, SmtpConfig.queueCooldownMs - since));
                continue;
            }

            rec.attempts++;
            rec.lastAttemptAt = System.currentTimeMillis();
            rec.status = SendRecord.Status.RETRYING.name();
            boolean ok = false;
            String err = "unknown";
            boolean permanent = false;
            try {
                SmtpSender.send(rec.message != null ? rec.message
                        : new MailMessage().to(rec.to).subject(rec.subject));
                ok = true;
            } catch (Exception e) {
                err = SmtpSender.errorTag(e);
                permanent = SmtpSender.isPermanent(e);
                rec.lastException = e;
            }
            rec.status = (ok ? SendRecord.Status.SENT : SendRecord.Status.FAILED).name();
            rec.error = ok ? "" : err;
            rec.permanentFailure = !ok && permanent;
            lastSendAt = System.currentTimeMillis();

            // Beta 1: 永久失败（且未开启强制重试）立即触发终态，不再空转重试
            boolean stopRetrying = permanent && !SmtpConfig.queueRetryPermanent5xx;
            boolean terminal = ok || stopRetrying || rec.attempts >= SmtpConfig.queueMaxRetries;
            if (terminal) fireCallback(rec, ok);

            boolean requeue = !ok && !terminal;
            synchronized (queue) {
                queue.pollFirst();
                if (requeue) {
                    rec.status = SendRecord.Status.PENDING.name();
                    queue.addLast(rec);
                }
            }
            addHistory(rec);
            saveQueue();
            saveHistory();
        }
    }

    private static void fireCallback(SendRecord rec, boolean ok) {
        SmtpApi.ResultCallback cb = rec.callback;
        if (cb == null) return;
        rec.callback = null;
        try { cb.onResult(ok, ok ? "sent" : rec.error); } catch (Exception ignored) {}
    }

    private static long backoffDelay(int attempts) {
        // 1s, 2s, 4s, 8s ... 上限 60s
        return Math.min(60_000L, 1000L << Math.min(attempts, 6));
    }

    private void addHistory(SendRecord rec) {
        history.add(rec);
        while (history.size() > SmtpConfig.queueMaxHistory) history.remove(0);
    }

    public List<SendRecord> getHistory() {
        List<SendRecord> copy = new ArrayList<>();
        synchronized (history) { copy.addAll(history); }
        Collections.reverse(copy);
        return copy;
    }

    public List<SendRecord> getPending() {
        synchronized (queue) { return new ArrayList<>(queue); }
    }

    public int pendingCount() { synchronized (queue) { return queue.size(); } }
    public int historyCount() { return history.size(); }

    public void clearHistory() {
        history.clear();
        try { Files.deleteIfExists(HISTORY_PATH); } catch (IOException ignored) {}
    }

    /** Beta 1: 取消一条尚未发出的队列记录，返回是否成功取消。 */
    public boolean cancel(String id) {
        if (id == null) return false;
        synchronized (queue) {
            for (java.util.Iterator<SendRecord> it = queue.iterator(); it.hasNext();) {
                SendRecord r = it.next();
                if (r.id.equals(id)) {
                    it.remove();
                    fireCallback(r, false);
                    saveQueue();
                    return true;
                }
            }
            return false;
        }
    }

    /** Beta 1: 等待队列清空（超时返回 false）。 */
    public boolean flush(long timeoutMs) {
        long deadline = System.currentTimeMillis() + Math.max(0, timeoutMs);
        while (pendingCount() > 0 && System.currentTimeMillis() < deadline) {
            sleep(50);
        }
        return pendingCount() == 0;
    }

    public void stop() { running.set(false); }

    // ——————————————————— 持久化（MiniJson + 原子写，零依赖） ———————————————————
    private void saveHistory() {
        StringBuilder sb = new StringBuilder("[\n");
        synchronized (history) {
            for (int i = 0; i < history.size(); i++) {
                if (i > 0) sb.append(",\n");
                sb.append("  ").append(recordJson(history.get(i), true));
            }
        }
        sb.append("\n]\n");
        writeAtomic(HISTORY_PATH, sb.toString());
    }

    private void saveQueue() {
        StringBuilder sb = new StringBuilder("[\n");
        synchronized (queue) {
            int i = 0;
            for (SendRecord r : queue) {
                if (i++ > 0) sb.append(",\n");
                sb.append("  ").append(recordJson(r, false));
            }
        }
        sb.append("\n]\n");
        writeAtomic(QUEUE_PATH, sb.toString());
    }

    private static String recordJson(SendRecord r, boolean includeStatus) {
        StringBuilder sb = new StringBuilder(256);
        sb.append('{');
        sb.append("\"id\":").append(MiniJson.quote(r.id))
          .append(",\"createdAt\":").append(r.createdAt)
          .append(",\"to\":").append(MiniJson.quote(r.to))
          .append(",\"subject\":").append(MiniJson.quote(r.subject));
        if (includeStatus) {
            sb.append(",\"status\":").append(MiniJson.quote(r.status))
              .append(",\"attempts\":").append(r.attempts)
              .append(",\"error\":").append(MiniJson.quote(r.error))
              .append(",\"permanentFailure\":").append(r.permanentFailure);
        } else {
            sb.append(",\"attempts\":").append(r.attempts);
        }
        sb.append(",\"message\":").append(messageJson(r.message));
        sb.append('}');
        return sb.toString();
    }

    /** 完整序列化 MailMessage：To/Cc/Bcc/HTML/优先级/附件（base64，受队列上限约束）。 */
    private static String messageJson(MailMessage m) {
        if (m == null) return "null";
        long total = 0;
        for (MailMessage.Attachment a : m.getAttachments()) total += a.content.length;
        boolean includeAttachments = total <= SmtpConfig.queueMaxAttachmentBytes;

        StringBuilder sb = new StringBuilder(256);
        sb.append('{');
        sb.append("\"to\":").append(strArrayJson(m.getTo()))
          .append(",\"cc\":").append(strArrayJson(m.getCc()))
          .append(",\"bcc\":").append(strArrayJson(m.getBcc()))
          .append(",\"subject\":").append(MiniJson.quote(m.getSubject()))
          .append(",\"body\":").append(MiniJson.quote(m.getBody()))
          .append(",\"htmlBody\":").append(MiniJson.quote(m.getHtmlBody()))
          .append(",\"priority\":").append(m.getPriority());
        if (includeAttachments) {
            sb.append(",\"attachments\":[");
            List<MailMessage.Attachment> atts = m.getAttachments();
            for (int i = 0; i < atts.size(); i++) {
                MailMessage.Attachment a = atts.get(i);
                if (i > 0) sb.append(',');
                sb.append("{\"filename\":").append(MiniJson.quote(a.filename))
                  .append(",\"mime\":").append(MiniJson.quote(a.mimeType))
                  .append(",\"content\":")
                  .append(MiniJson.quote(Base64.getEncoder().encodeToString(a.content)))
                  .append('}');
            }
            sb.append(']');
        } else {
            sb.append(",\"attachmentsDropped\":true");
        }
        sb.append('}');
        return sb.toString();
    }

    private static String strArrayJson(List<String> list) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(MiniJson.quote(list.get(i)));
        }
        return sb.append(']').toString();
    }

    private static MailMessage messageFromJson(Object obj) {
        if (!(obj instanceof Map<?, ?> map)) return null;
        MailMessage m = new MailMessage();
        m.to(strArray(map, "to"));
        m.cc(strArray(map, "cc"));
        m.bcc(strArray(map, "bcc"));
        m.subject(MiniJson.str(map, "subject", ""));
        String body = MiniJson.str(map, "body", "");
        if (MiniJson.boolOr(map, "attachmentsDropped", false)) {
            body += "\n【注：附件超过队列上限，重启后仅保留正文】";
        }
        m.body(body);
        m.htmlBody(MiniJson.str(map, "htmlBody", ""));
        m.priority(MiniJson.integer(map, "priority", 0));
        for (Object a : MiniJson.array(map, "attachments")) {
            if (!(a instanceof Map<?, ?> am)) continue;
            String b64 = MiniJson.str(am, "content", "");
            try {
                byte[] bytes = Base64.getDecoder().decode(b64);
                m.attach(new MailMessage.Attachment(
                        MiniJson.str(am, "filename", "attachment.bin"),
                        bytes, MiniJson.str(am, "mime", "application/octet-stream")));
            } catch (IllegalArgumentException ignored) {}
        }
        return m;
    }

    private static String[] strArray(Object map, String key) {
        List<Object> arr = MiniJson.array(map, key);
        List<String> out = new ArrayList<>();
        for (Object o : arr) if (o instanceof String s && !s.isBlank()) out.add(s);
        return out.toArray(new String[0]);
    }

    /** 恢复磁盘队列（兼容 alpha 时代的扁平字段：to/subject/body）。 */
    public void loadQueue() {
        String raw = read(QUEUE_PATH);
        if (raw == null || raw.isBlank()) return;
        Object parsed;
        try { parsed = MiniJson.parse(raw); } catch (IllegalArgumentException e) { return; }
        if (!(parsed instanceof List<?> list)) return;
        int restored = 0;
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) continue;
            String id = MiniJson.str(map, "id", "");
            String to = MiniJson.str(map, "to", "");
            MailMessage msg = messageFromJson(map.get("message"));
            if (msg == null) {
                msg = new MailMessage(to, MiniJson.str(map, "subject", ""), MiniJson.str(map, "body", ""));
            }
            if (msg.getAllRecipients().isEmpty()) {
                if (to.isBlank()) continue;
                msg.to(to);
            }
            SendRecord rec = new SendRecord(to.isBlank() ? String.join(",", msg.getTo()) : to,
                    msg.getSubject(), msg);
            if (!id.isEmpty()) rec.id = id;
            rec.attempts = MiniJson.integer(map, "attempts", 0);
            rec.status = SendRecord.Status.PENDING.name();
            synchronized (queue) {
                boolean dup = false;
                for (SendRecord existing : queue) if (existing.id.equals(rec.id)) { dup = true; break; }
                if (!dup) { queue.addLast(rec); restored++; }
            }
        }
        if (restored > 0) saveQueue();
    }

    /** 按记录 ID 查询当前状态（队列或历史）。 */
    public SendRecord findById(String id) {
        if (id == null) return null;
        synchronized (queue) {
            for (SendRecord r : queue) if (r.id.equals(id)) return r;
        }
        return findInHistory(id);
    }

    private SendRecord findInHistory(String id) {
        synchronized (history) {
            for (SendRecord r : history) if (r.id.equals(id)) return r;
        }
        return null;
    }

    /** 重试失败/中断的记录，返回重新入队条数。 */
    public int retryFailed() {
        int n = 0;
        synchronized (history) {
            for (SendRecord r : history) {
                if (!r.retryable) continue;
                SendRecord.Status st = r.statusEnum();
                if (st != SendRecord.Status.FAILED && st != SendRecord.Status.RETRYING) continue;
                if (r.message == null) continue;
                r.message.priority(Math.max(-1, Math.min(1, r.message.getPriority())));
                SendRecord fresh = enqueue(r.message, r.callback);
                r.callback = null;
                r.retryable = false;
                if (fresh != null) n++;
            }
        }
        if (n > 0) saveHistory();
        return n;
    }

    /** 统计 [sent, failed, pending, retrying]。 */
    public int[] stats() {
        int[] out = new int[4];
        synchronized (history) {
            for (SendRecord r : history) {
                switch (r.statusEnum()) {
                    case SENT: out[0]++; break;
                    case FAILED: out[1]++; break;
                    case PENDING: out[2]++; break;
                    case RETRYING: out[3]++; break;
                }
            }
        }
        synchronized (queue) {
            for (SendRecord r : queue) {
                if (r.statusEnum() == SendRecord.Status.RETRYING) out[3]++;
                else out[2]++;
            }
        }
        return out;
    }

    /** 恢复磁盘历史（完整消息字段，可从历史重试并保留附件）。 */
    public void loadHistory() {
        String s = read(HISTORY_PATH);
        if (s == null || s.isBlank()) return;
        Object parsed;
        try { parsed = MiniJson.parse(s); } catch (IllegalArgumentException e) { return; }
        if (!(parsed instanceof List<?> list)) return;
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) continue;
            String to = MiniJson.str(map, "to", "");
            String subject = MiniJson.str(map, "subject", "");
            MailMessage msg = messageFromJson(map.get("message"));
            if (msg == null) msg = new MailMessage(to, subject, MiniJson.str(map, "body", ""));
            SendRecord r = new SendRecord(to, subject, msg);
            String id = MiniJson.str(map, "id", "");
            if (!id.isEmpty()) r.id = id;
            r.status = MiniJson.str(map, "status", SendRecord.Status.FAILED.name());
            r.error = MiniJson.str(map, "error", "");
            r.attempts = MiniJson.integer(map, "attempts", 0);
            r.createdAt = MiniJson.longInt(map, "createdAt", System.currentTimeMillis());
            r.permanentFailure = MiniJson.boolOr(map, "permanentFailure", false);
            history.add(r);
        }
    }

    private static void writeAtomic(Path p, String s) {
        Path tmp = p.resolveSibling(p.getFileName() + ".tmp");
        try {
            Files.createDirectories(p.getParent());
            Files.write(tmp, s.getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ignored) {}
    }

    private static String read(Path p) {
        try { return Files.exists(p) ? new String(Files.readAllBytes(p), StandardCharsets.UTF_8) : null; }
        catch (IOException e) { return null; }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static final MailQueue INSTANCE = new MailQueue();
    public static MailQueue instance() { return INSTANCE; }

    private MailQueue() {}
}
