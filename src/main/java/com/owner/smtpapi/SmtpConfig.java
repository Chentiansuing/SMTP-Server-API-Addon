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
            timeoutMs = parseInt(p.getProperty("timeout.ms"), 10000);
            queueMaxRetries = Math.max(1, parseInt(p.getProperty("queue.max.retries"), 3));
            queueCooldownMs = Math.max(0, parseInt(p.getProperty("queue.cooldown.ms"), 1500));
            queueMaxHistory = Math.max(1, parseInt(p.getProperty("queue.max.history"), 50));
            queueRestore = Boolean.parseBoolean(p.getProperty("queue.restore", "true"));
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
