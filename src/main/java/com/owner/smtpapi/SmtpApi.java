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
                status = e.getClass().getSimpleName();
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
