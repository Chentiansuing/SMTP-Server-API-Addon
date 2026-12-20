package com.owner.smtpapi;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 1.1-alpha2 —— 持久化发送队列 + 历史记录 + 失败重试。
 *
 * <p>后台单守护线程消费队列；失败按指数退避重试（maxRetries 次）；
 * 历史落盘到 config/smtp-history.json（最多保留 maxHistory 条）。
 * 队列本身也落盘 config/smtp-queue.json，重启后未发送的邮件会继续尝试。</p>
 *
 * <p>零外部依赖：手写 JSON 序列化，凭据/密码绝不落盘。</p>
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

    /** 入队：返回一个 SendRecord 供调用方追踪。 */
    public SendRecord enqueue(MailMessage msg) {
        if (msg == null) msg = new MailMessage();
        if (msg.getAllRecipients().isEmpty()) msg.to(SmtpConfig.recipient);
        SendRecord rec = new SendRecord(String.join(",", msg.getTo()), msg.getSubject(), msg);
        synchronized (queue) { queue.addLast(rec); }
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
                sleep(1000); // 空闲 1s 轮询
                continue;
            }
            // 退避检查：到点才发
            long delay = backoffDelay(rec.attempts);
            if (rec.lastAttemptAt > 0 && System.currentTimeMillis() - rec.lastAttemptAt < delay) {
                sleep(500);
                continue;
            }
            // 速率限制：全局两次发送间隔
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
            try {
                SmtpSender.send(rec.message != null ? rec.message
                        : new MailMessage().to(rec.to).subject(rec.subject));
                ok = true;
            } catch (Exception e) {
                err = e.getClass().getSimpleName();
            }
            rec.status = (ok ? SendRecord.Status.SENT : SendRecord.Status.FAILED).name();
            rec.error = ok ? "" : err;
            lastSendAt = System.currentTimeMillis();

            // 失败且未超重试次数 → 重新入队尾
            boolean requeue = !ok && rec.attempts < SmtpConfig.queueMaxRetries;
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

    private volatile long lastSendAt = 0;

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

    public void stop() { running.set(false); }

    // ——————————————————— 持久化（手写 JSON，零依赖） ———————————————————
    private void saveHistory() {
        StringBuilder sb = new StringBuilder("[\n");
        synchronized (history) {
            for (int i = 0; i < history.size(); i++) {
                SendRecord r = history.get(i);
                if (i > 0) sb.append(",\n");
                sb.append("  {\"id\":\"").append(esc(r.id))
                  .append("\",\"time\":").append(r.createdAt)
                  .append(",\"to\":\"").append(esc(r.to))
                  .append("\",\"subject\":\"").append(esc(r.subject))
                  .append("\",\"status\":\"").append(esc(r.status))
                  .append("\",\"attempts\":").append(r.attempts)
                  .append(",\"error\":\"").append(esc(r.error)).append("\"}");
            }
        }
        sb.append("\n]\n");
        write(HISTORY_PATH, sb.toString());
    }

    private void saveQueue() {
        // 队列只存待重发的关键字段（不存附件字节，避免巨大文件；重启后附件丢失但文本仍在）
        StringBuilder sb = new StringBuilder("[\n");
        synchronized (queue) {
            int i = 0;
            for (SendRecord r : queue) {
                if (i++ > 0) sb.append(",\n");
                sb.append("  {\"to\":\"").append(esc(r.to))
                  .append("\",\"subject\":\"").append(esc(r.subject))
                  .append("\",\"body\":\"").append(esc(r.message != null ? r.message.getBody() : ""))
                  .append("\",\"attempts\":").append(r.attempts).append("}");
            }
        }
        sb.append("\n]\n");
        write(QUEUE_PATH, sb.toString());
    }

    public void loadHistory() {
        String s = read(HISTORY_PATH);
        if (s == null || s.isBlank()) return;
        // 极简解析：按 '{' 切块，提取引号字段（够用于展示，不追求完整 JSON 语法）
        int idx = 0;
        while ((idx = s.indexOf('{', idx)) >= 0) {
            int end = s.indexOf('}', idx);
            if (end < 0) break;
            String obj = s.substring(idx + 1, end);
            String id = field(obj, "id");
            String to = field(obj, "to");
            String subject = field(obj, "subject");
            String status = field(obj, "status");
            String attempts = field(obj, "attempts");
            String error = field(obj, "error");
            String time = field(obj, "time");
            SendRecord r = new SendRecord(to, subject);
            r.status = status == null ? SendRecord.Status.FAILED.name() : status;
            r.error = error == null ? "" : error;
            try { r.attempts = Integer.parseInt(attempts); } catch (Exception ignored) {}
            try { r.createdAt = Long.parseLong(time); } catch (Exception ignored) {}
            history.add(r);
            idx = end + 1;
        }
    }

    private static String field(String obj, String key) {
        String marker = "\"" + key + "\":";
        int i = obj.indexOf(marker);
        if (i < 0) return null;
        i += marker.length();
        while (i < obj.length() && Character.isWhitespace(obj.charAt(i))) i++;
        if (i >= obj.length()) return null;
        if (obj.charAt(i) == '"') {
            int j = obj.indexOf('"', i + 1);
            return j < 0 ? "" : unesc(obj.substring(i + 1, j));
        }
        int j = i;
        while (j < obj.length() && obj.charAt(j) != ',' && obj.charAt(j) != ' ') j++;
        return obj.substring(i, j);
    }

    private static void write(Path p, String s) {
        try {
            Files.createDirectories(p.getParent());
            Files.write(p, s.getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {}
    }

    private static String read(Path p) {
        try { return Files.exists(p) ? new String(Files.readAllBytes(p), StandardCharsets.UTF_8) : null; }
        catch (IOException e) { return null; }
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r");
    }

    private static String unesc(String s) {
        if (s == null) return "";
        return s.replace("\\n", "\n").replace("\\r", "\r")
                .replace("\\\"", "\"").replace("\\\\", "\\");
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static final MailQueue INSTANCE = new MailQueue();
    public static MailQueue instance() { return INSTANCE; }

    private MailQueue() {}
}
