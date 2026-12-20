package com.owner.smtpapi;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 1.1-alpha2 —— 邮件模板系统：预设模板 + {{变量}} 占位符替换。
 *
 * <p>调用方：
 * <pre>
 *   MailMessage m = MailTemplate.render(MailTemplate.BUG_REPORT,
 *       Map.of("mod", "StarCore Tech", "version", "1.3", "detail", "启动崩溃"));
 *   SmtpApi.send(m);
 * </pre>
 * 未提供的变量保留原样（便于调试），提供的变量做 HTML/文本安全替换。</p>
 *
 * @since 1.1-alpha2
 */
public final class MailTemplate {

    public final String id;
    public final String name;
    public final String subject;
    public final String body;
    public final String htmlBody;

    public MailTemplate(String id, String name, String subject, String body, String htmlBody) {
        this.id = id; this.name = name; this.subject = subject;
        this.body = body; this.htmlBody = htmlBody == null ? "" : htmlBody;
    }

    /** 内置：玩家反馈 */
    public static final MailTemplate FEEDBACK = new MailTemplate(
            "feedback", "玩家反馈",
            "【反馈】{{game}} - {{mod}} {{version}}",
            "游戏：{{game}}\n模组：{{mod}} {{version}}\n玩家：{{player}}\n\n{{message}}\n\n---\n由 SMTP Server API Addon 发送",
            "");

    /** 内置：崩溃/错误报告 */
    public static final MailTemplate BUG_REPORT = new MailTemplate(
            "bug_report", "崩溃报告",
            "【崩溃】{{mod}} {{version}} - {{title}}",
            "模组：{{mod}} {{version}}\n标题：{{title}}\n\n【详情】\n{{detail}}\n\n【复现步骤】\n{{steps}}\n\n---\n由 SMTP Server API Addon 发送",
            "");

    /** 内置：通用通知 */
    public static final MailTemplate NOTIFY = new MailTemplate(
            "notify", "通用通知",
            "【通知】{{title}}",
            "{{title}}\n\n{{message}}\n\n---\n由 SMTP Server API Addon 发送",
            "");

    /** 内置：空白模板（调用方自定义全部内容） */
    public static final MailTemplate BLANK = new MailTemplate(
            "blank", "空白", "{{subject}}", "{{message}}", "");

    public static final MailTemplate[] ALL = { FEEDBACK, BUG_REPORT, NOTIFY, BLANK };

    public static MailTemplate find(String id) {
        for (MailTemplate t : ALL) if (t.id.equals(id)) return t;
        return null;
    }

    /** 用变量渲染模板，返回可直接发送的 MailMessage（收件人用配置默认）。 */
    public static MailMessage render(MailTemplate t, Map<String, String> vars) {
        if (t == null) t = BLANK;
        Map<String, String> v = vars == null ? new LinkedHashMap<>() : vars;
        return new MailMessage()
                .to(SmtpConfig.recipient)
                .subject(replace(t.subject, v))
                .body(replace(t.body, v))
                .htmlBody(replace(t.htmlBody, v));
    }

    /** 渲染并追加额外收件人。 */
    public static MailMessage render(MailTemplate t, Map<String, String> vars, String... extraTo) {
        MailMessage m = render(t, vars);
        if (extraTo != null) m.to(extraTo);
        return m;
    }

    /** 替换 {{key}}，未提供的变量原样保留。 */
    public static String replace(String text, Map<String, String> vars) {
        if (text == null || text.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(text.length() + 64);
        int i = 0;
        while (i < text.length()) {
            int open = text.indexOf("{{", i);
            if (open < 0) { sb.append(text, i, text.length()); break; }
            int close = text.indexOf("}}", open + 2);
            if (close < 0) { sb.append(text, i, text.length()); break; }
            sb.append(text, i, open);
            String key = text.substring(open + 2, close).trim();
            String value = vars.get(key);
            if (value != null) sb.append(value);
            else sb.append(text, open, close + 2); // 保留未替换变量
            i = close + 2;
        }
        return sb.toString();
    }

    private MailTemplate() { throw new AssertionError(); }
}
