package com.owner.smtpapi;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Properties;

/**
 * SMTP Server API Addon 配置 —— config/smtp-api.properties
 *
 * 两种发件通道可切换：
 *  - mode=formsubmit（默认）：免密中继，无需发件账号；收件人需先在 formsubmit.co 验证一次。
 *  - mode=smtp：标准 SMTP，需填 host/port/user/password/from，并开启 TLS。
 *
 * 1.1 Beta 1 新增 AUTH 机制协商、OAuth2、FormSubmit 附件上限与队列附件上限。
 */
public final class SmtpConfig {

    /** 发送通道：formsubmit 或 smtp */
    public static String mode = "formsubmit";
    /** 默认收件人（作者邮箱，可被调用方覆盖） */
    public static String recipient = "abcdefgabcdefg2026@yeah.net";
    /** FormSubmit AJAX 端点前缀 */
    public static String formsubmitEndpoint = "https://formsubmit.co/ajax/";
    /** SMTP 服务器 */
    public static String smtpHost = "smtp.yeah.net";
    public static int smtpPort = 465;
    public static String smtpUser = "";
    public static String smtpPassword = "";
    public static String smtpFrom = "";
    /** SMTP 是否使用 SSL（465=true；587 用 STARTTLS=false） */
    public static boolean smtpSsl = true;
    /** 连接/读取超时（毫秒） */
    public static int timeoutMs = 10000;

    // ——— 1.1-alpha2: 队列与重试 ———
    /** 队列最大重试次数（含首次） */
    public static int queueMaxRetries = 3;
    /** 队列两次发送最小间隔（毫秒），防速率限制 */
    public static int queueCooldownMs = 1500;
    /** 历史记录最多保留条数 */
    public static int queueMaxHistory = 50;
    /** 1.1-alpha3: 启动时是否恢复磁盘上的待发队列 */
    public static boolean queueRestore = true;

    // ——— 1.1-beta1: 认证协商、附件与失败分类 ———
    /** AUTH 机制：auto / plain / login / xoauth2 */
    public static String smtpAuthMechanism = "auto";
    /** XOAUTH2 Bearer token（可选；绝不打印到日志） */
    public static String smtpOAuth2Token = "";
    /** FormSubmit 所有附件原始字节总上限 */
    public static int formsubmitMaxAttachmentBytes = 262144;
    /** 持久化队列单封邮件附件字节总上限（超出则只存文本，不丢附件给在线发送） */
    public static int queueMaxAttachmentBytes = 524288;
    /** 永久 5xx（535/550/551/552/553 等）是否立即放弃重试 */
    public static boolean queueRetryPermanent5xx = false;

    private static final Path CONFIG_PATH = Paths.get("config", "smtp-api.properties");

    public static void load() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            Properties p = new Properties();
            if (Files.exists(CONFIG_PATH)) {
                try (Reader r = Files.newBufferedReader(CONFIG_PATH, StandardCharsets.UTF_8)) { p.load(r); }
            }
            mode = p.getProperty("mode", "formsubmit").trim().toLowerCase();
            recipient = p.getProperty("recipient", "abcdefgabcdefg2026@yeah.net").trim();
            formsubmitEndpoint = p.getProperty("formsubmit.endpoint", "https://formsubmit.co/ajax/").trim();
            smtpHost = p.getProperty("smtp.host", "smtp.yeah.net").trim();
            smtpPort = parseInt(p.getProperty("smtp.port"), 465);
            smtpUser = p.getProperty("smtp.user", "").trim();
            smtpPassword = p.getProperty("smtp.password", "").trim();
            smtpFrom = p.getProperty("smtp.from", "").trim();
            if (smtpFrom.isEmpty()) smtpFrom = smtpUser;
            smtpSsl = Boolean.parseBoolean(p.getProperty("smtp.ssl", "true"));
            timeoutMs = Math.max(1000, parseInt(p.getProperty("timeout.ms"), 10000));
            queueMaxRetries = Math.max(1, parseInt(p.getProperty("queue.max.retries"), 3));
            queueCooldownMs = Math.max(0, parseInt(p.getProperty("queue.cooldown.ms"), 1500));
            queueMaxHistory = Math.max(1, parseInt(p.getProperty("queue.max.history"), 50));
            queueRestore = Boolean.parseBoolean(p.getProperty("queue.restore", "true"));
            smtpAuthMechanism = p.getProperty("smtp.auth.mechanism", "auto").trim().toLowerCase();
            smtpOAuth2Token = p.getProperty("smtp.oauth2.token", "").trim();
            formsubmitMaxAttachmentBytes = Math.max(0, parseInt(p.getProperty("formsubmit.max.attachment.bytes"), 262144));
            queueMaxAttachmentBytes = Math.max(0, parseInt(p.getProperty("queue.max.attachment.bytes"), 524288));
            queueRetryPermanent5xx = Boolean.parseBoolean(p.getProperty("queue.retry.permanent.5xx", "false"));
            save(); // 写回默认模板
        } catch (Exception e) {
            System.err.println("[SMTP API] config load failed: " + e.getMessage());
        }
    }

    public static void save() {
        try {
            Properties p = new Properties();
            p.setProperty("mode", mode);
            p.setProperty("recipient", recipient);
            p.setProperty("formsubmit.endpoint", formsubmitEndpoint);
            p.setProperty("smtp.host", smtpHost);
            p.setProperty("smtp.port", String.valueOf(smtpPort));
            p.setProperty("smtp.user", smtpUser);
            p.setProperty("smtp.password", smtpPassword);
            p.setProperty("smtp.from", smtpFrom);
            p.setProperty("smtp.ssl", String.valueOf(smtpSsl));
            p.setProperty("timeout.ms", String.valueOf(timeoutMs));
            p.setProperty("queue.max.retries", String.valueOf(queueMaxRetries));
            p.setProperty("queue.cooldown.ms", String.valueOf(queueCooldownMs));
            p.setProperty("queue.max.history", String.valueOf(queueMaxHistory));
            p.setProperty("queue.restore", String.valueOf(queueRestore));
            p.setProperty("smtp.auth.mechanism", smtpAuthMechanism);
            p.setProperty("smtp.oauth2.token", smtpOAuth2Token);
            p.setProperty("formsubmit.max.attachment.bytes", String.valueOf(formsubmitMaxAttachmentBytes));
            p.setProperty("queue.max.attachment.bytes", String.valueOf(queueMaxAttachmentBytes));
            p.setProperty("queue.retry.permanent.5xx", String.valueOf(queueRetryPermanent5xx));
            try (Writer w = Files.newBufferedWriter(CONFIG_PATH, StandardCharsets.UTF_8)) {
                p.store(w, "SMTP Server API Addon config | mode=formsubmit|smtp");
            }
        } catch (Exception e) {
            System.err.println("[SMTP API] config save failed: " + e.getMessage());
        }
    }

    private static int parseInt(String v, int def) {
        try { return v == null ? def : Integer.parseInt(v.trim()); }
        catch (Exception e) { return def; }
    }

    private SmtpConfig() {}
}
