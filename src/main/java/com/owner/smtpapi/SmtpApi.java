package com.owner.smtpapi;

import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * SMTP Server API Addon —— 公开 API 门面（前置库）。
 *
 * <p>其他模组只需调用本类即可异步发送邮件，无需关心底层通道。
 * 通道由 config/smtp-api.properties 的 mode 决定：
 * formsubmit（免密中继，默认）或 smtp（标准 SMTP，需凭据）。</p>
 *
 * <p>1.1 新增：富邮件（多收件人/CC/BCC/HTML/附件）、邮件模板、
 * 持久化发送队列（失败重试）、历史记录。旧接口 100% 兼容。</p>
 *
 * <p>用法示例：
 * <pre>
 *   // 旧接口仍可用
 *   SmtpApi.send("someone@example.com", "标题", "正文", callback);
 *
 *   // 1.1 富邮件
 *   MailMessage m = new MailMessage("a@x.com", "标题", "正文")
 *       .cc("b@x.com").attach("log.txt", bytes);
 *   SmtpApi.send(m, callback);
 *
 *   // 1.1 模板
 *   MailMessage t = MailTemplate.render(MailTemplate.BUG_REPORT,
 *       Map.of("mod", "SCT", "version", "1.3", "detail", "崩溃"));
 *   SmtpApi.send(t);
 *
 *   // 1.1 队列（失败自动重试，可查历史）
 *   SendRecord rec = SmtpApi.enqueue(m);
 *   List&lt;SendRecord&gt; history = SmtpApi.getHistory();
 * </pre>
 * 发送在守护线程执行，永不阻塞游戏主线程。凭据绝不打印。</p>
 *
 * @since 1.0.0
 */
public final class SmtpApi {

    public static final String MOD_ID = "smtpserverapiaddon";
    /** API 版本：1.1（1.1-alpha2 起） */
    public static final String API_VERSION = "1.1";
    /** 1.1 内部修订号：alpha3 = 3；Beta 1 = 4（AUTH 协商/完整持久化/取消/失败分类；旧接口不变） */
    public static final String API_REVISION = "4";
    /** 发布阶段标签：Alpha 1..3 / Beta 1 */
    public static final String API_STAGE = "Beta 1";

    private static final ExecutorService POOL = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "SMTP-API-Worker");
        t.setDaemon(true);
        return t;
    });

    /** 发送结果回调：success=true 表示邮件已提交给通道。 */
    public interface ResultCallback {
        void onResult(boolean success, String message);
    }

    // ——————————————— 旧接口（兼容） ———————————————
    /** 异步发送邮件。收件人若传 null/空，则使用配置里的默认收件人。 */
    public static void send(String to, String subject, String body, ResultCallback callback) {
        send(new MailMessage(to, subject, body), callback);
    }

    /** 无回调的简化发送。 */
    public static void send(String to, String subject, String body) {
        send(to, subject, body, null);
    }

    // ——————————————— 1.1 新接口 ———————————————
    /** 异步发送富邮件（多收件人/CC/BCC/HTML/附件）。 */
    public static void send(MailMessage msg, ResultCallback callback) {
        final MailMessage m = msg == null ? new MailMessage() : msg;
        if (m.getAllRecipients().isEmpty()) m.to(SmtpConfig.recipient);
        POOL.execute(() -> {
            boolean ok = false;
            String status = "sent";
            try {
                SmtpSender.send(m);
                ok = true;
            } catch (Exception e) {
                status = SmtpSender.errorTag(e);
                // 不打印异常详情，避免泄露 SMTP 凭据或服务器信息
            }
            if (callback != null) {
                try { callback.onResult(ok, status); } catch (Exception ignored) {}
            }
        });
    }

    /** 富邮件无回调发送。 */
    public static void send(MailMessage msg) { send(msg, null); }

    /** 用模板发送（变量替换后异步发出）。 */
    public static void sendTemplated(MailTemplate template, Map<String, String> vars, ResultCallback callback) {
        send(MailTemplate.render(template, vars), callback);
    }

    /** 用模板发送（无回调）。 */
    public static void sendTemplated(MailTemplate template, Map<String, String> vars) {
        sendTemplated(template, vars, null);
    }

    /** 入队发送：失败自动重试（指数退避），可通过历史追踪。 */
    public static SendRecord enqueue(MailMessage msg) {
        return queue().enqueue(msg);
    }

    /** 入队发送（纯文本）。 */
    public static SendRecord enqueue(String to, String subject, String body) {
        return enqueue(new MailMessage(to, subject, body));
    }

    /** 1.1-alpha3: 入队并注册终态回调（成功或重试耗尽各调用一次）。 */
    public static SendRecord enqueue(MailMessage msg, ResultCallback callback) {
        return queue().enqueue(msg, callback);
    }

    /** 1.1-alpha3: 批量入队富邮件，返回记录 ID 列表（按队列速率限制逐封发送）。 */
    public static java.util.List<String> sendBulk(java.util.List<MailMessage> messages, ResultCallback callback) {
        java.util.List<String> ids = new java.util.ArrayList<>();
        if (messages == null) return ids;
        for (MailMessage msg : messages) ids.add(enqueue(msg, callback).id);
        return ids;
    }

    /** 1.1-alpha3: 模板批量渲染并发送（每个变量表生成一封个性化邮件）。 */
    public static java.util.List<String> sendBatch(MailTemplate template,
            java.util.List<java.util.Map<String, String>> varsList, ResultCallback callback) {
        java.util.List<String> ids = new java.util.ArrayList<>();
        if (varsList == null) return ids;
        for (java.util.Map<String, String> vars : varsList) {
            ids.add(enqueue(MailTemplate.render(template, vars), callback).id);
        }
        return ids;
    }

    /** 1.1-alpha3: 按记录 ID 查询当前状态（队列或历史）。 */
    public static SendRecord getStatus(String id) { return queue().findById(id); }

    /** 1.1-alpha3: 重试失败记录，返回重新入队条数。 */
    public static int retryFailed() { return queue().retryFailed(); }

    /** 1.1-alpha3: 统计 [sent, failed, pending, retrying]。 */
    public static int[] getStats() { return queue().stats(); }

    /** 1.1-beta1: 取消待发队列中的一封邮件（已发出/已进历史则不可取消）。 */
    public static boolean cancel(String id) { return queue().cancel(id); }

    /** 1.1-beta1: 等待队列清空（超时返回 false）。 */
    public static boolean flush(long timeoutMs) { return queue().flush(timeoutMs); }

    /** 1.1-beta1: 配置自检；返回 null 表示可用，否则为问题描述（不含凭据）。 */
    public static String checkConfig() {
        if (!"formsubmit".equals(SmtpConfig.mode) && !"smtp".equals(SmtpConfig.mode)) {
            return "unknown mode: " + SmtpConfig.mode;
        }
        if (SmtpConfig.formsubmitMaxAttachmentBytes < 0 || SmtpConfig.queueMaxAttachmentBytes < 0) {
            return "invalid attachment limit";
        }
        if ("smtp".equals(SmtpConfig.mode)) {
            String mech = SmtpConfig.smtpAuthMechanism;
            if (!mech.equals("auto") && !mech.equals("plain") && !mech.equals("login") && !mech.equals("xoauth2")) {
                return "unknown smtp.auth.mechanism: " + mech;
            }
            if (mech.equals("xoauth2") && SmtpConfig.smtpOAuth2Token.isBlank()) {
                return "smtp.oauth2.token missing";
            }
            if (SmtpConfig.smtpHost.isBlank()) return "smtp.host missing";
            if (SmtpConfig.smtpPort <= 0 || SmtpConfig.smtpPort > 65535) return "invalid smtp.port";
            if (SmtpConfig.smtpUser.isEmpty()) return "smtp.user missing";
            if (!mech.equals("xoauth2") && SmtpConfig.smtpPassword.isEmpty()) {
                return "smtp.password missing";
            }
        } else if (SmtpConfig.recipient.isBlank()) {
            return "recipient missing";
        } else if (!looksLikeEmail(SmtpConfig.recipient)) {
            return "invalid recipient address";
        }
        return null;
    }

    private static boolean looksLikeEmail(String s) {
        int at = s.indexOf('@');
        return at > 0 && at < s.length() - 1 && s.indexOf('\r') < 0 && s.indexOf('\n') < 0
                && s.indexOf(' ', at) < 0;
    }

    /** 获取发送历史（ newest-first，不含凭据）。 */
    public static java.util.List<SendRecord> getHistory() { return queue().getHistory(); }

    /** 获取当前待发送队列。 */
    public static java.util.List<SendRecord> getPending() { return queue().getPending(); }

    /** 清空发送历史。 */
    public static void clearHistory() { queue().clearHistory(); }

    /** 队列单例。 */
    public static MailQueue queue() { return MailQueue.instance(); }

    /** 当前发送通道：formsubmit / smtp。 */
    public static String getMode() { return SmtpConfig.mode; }

    /** 默认收件人。 */
    public static String getRecipient() { return SmtpConfig.recipient; }

    /** API 是否就绪（配置已加载）。 */
    public static boolean isAvailable() { return true; }

    private SmtpApi() {}
}
