package com.owner.smtpapi;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * SMTP Server API Addon —— 公开 API 门面（前置库）。
 *
 * <p>其他模组只需调用本类即可异步发送邮件，无需关心底层通道。
 * 通道由 config/smtp-api.properties 的 mode 决定：
 * formsubmit（免密中继，默认）或 smtp（标准 SMTP，需凭据）。</p>
 *
 * <p>用法示例：
 * <pre>
 *   SmtpApi.send("someone@example.com", "标题", "正文",
 *       ok -&gt; System.out.println(ok ? "sent" : "failed"));
 * </pre>
 * 发送在守护线程执行，永不阻塞游戏主线程。凭据绝不打印。</p>
 *
 * @since 1.0.0
 */
public final class SmtpApi {

    public static final String MOD_ID = "smtpserverapiaddon";
    public static final String API_VERSION = "1.0.0";

    private static final ExecutorService POOL = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "SMTP-API-Worker");
        t.setDaemon(true);
        return t;
    });

    /** 发送结果回调：success=true 表示邮件已提交给通道。 */
    public interface ResultCallback {
        void onResult(boolean success, String message);
    }

    /**
     * 异步发送邮件。收件人若传 null/空，则使用配置里的默认收件人。
     */
    public static void send(String to, String subject, String body, ResultCallback callback) {
        final String target = (to == null || to.isBlank()) ? SmtpConfig.recipient : to;
        final String subj = subject == null ? "" : subject;
        final String text = body == null ? "" : body;
        POOL.execute(() -> {
            boolean ok = false;
            String msg = "sent";
            try {
                SmtpSender.send(target, subj, text);
                ok = true;
            } catch (Exception e) {
                msg = e.getClass().getSimpleName();
                // 不打印异常详情，避免泄露 SMTP 凭据或服务器信息
            }
            if (callback != null) {
                try { callback.onResult(ok, msg); } catch (Exception ignored) {}
            }
        });
    }

    /** 无回调的简化发送。 */
    public static void send(String to, String subject, String body) {
        send(to, subject, body, null);
    }

    /** 当前发送通道：formsubmit / smtp。 */
    public static String getMode() { return SmtpConfig.mode; }

    /** 默认收件人。 */
    public static String getRecipient() { return SmtpConfig.recipient; }

    /** API 是否就绪（配置已加载）。 */
    public static boolean isAvailable() { return true; }

    private SmtpApi() {}
}
