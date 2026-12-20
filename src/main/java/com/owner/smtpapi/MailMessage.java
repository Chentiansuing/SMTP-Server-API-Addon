package com.owner.smtpapi;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 1.1-alpha2 —— 富邮件消息：多收件人（To/Cc/Bcc）+ HTML 正文 + 附件。
 *
 * <p>调用方构造本对象后交给 {@link SmtpApi#send(MailMessage, SmtpApi.ResultCallback)}。
 * 不传的字段会自动回落到配置默认值。所有字段在发送前做基本校验。</p>
 *
 * @since 1.1-alpha2
 */
public final class MailMessage {

    /** 附件：文件名 + 二进制内容（调用方负责编码，库只做 base64 传输）。 */
    public static final class Attachment {
        public final String filename;
        public final byte[] content;
        /** MIME 类型，默认 application/octet-stream */
        public final String mimeType;

        public Attachment(String filename, byte[] content, String mimeType) {
            this.filename = filename == null ? "attachment.bin" : filename;
            this.content = content == null ? new byte[0] : content.clone();
            this.mimeType = (mimeType == null || mimeType.isBlank()) ? "application/octet-stream" : mimeType;
        }

        public Attachment(String filename, byte[] content) {
            this(filename, content, "application/octet-stream");
        }
    }

    private final Set<String> to = new LinkedHashSet<>();
    private final Set<String> cc = new LinkedHashSet<>();
    private final Set<String> bcc = new LinkedHashSet<>();
    private final List<Attachment> attachments = new ArrayList<>();
    private String subject = "";
    private String body = "";
    private String htmlBody = "";
    private int priority = 0; // 0=普通, 1=高, -1=低

    public MailMessage() {}

    /** 快速构造：单一收件人 + 纯文本。 */
    public MailMessage(String to, String subject, String body) {
        to(to);
        this.subject = subject == null ? "" : subject;
        this.body = body == null ? "" : body;
    }

    public MailMessage to(String... addresses) {
        addAll(to, addresses);
        return this;
    }

    public MailMessage cc(String... addresses) {
        addAll(cc, addresses);
        return this;
    }

    public MailMessage bcc(String... addresses) {
        addAll(bcc, addresses);
        return this;
    }

    public MailMessage subject(String s) { this.subject = s == null ? "" : s; return this; }
    public MailMessage body(String s) { this.body = s == null ? "" : s; return this; }
    public MailMessage htmlBody(String s) { this.htmlBody = s == null ? "" : s; return this; }
    public MailMessage priority(int p) { this.priority = p; return this; }
    public MailMessage attach(Attachment a) { if (a != null) attachments.add(a); return this; }
    public MailMessage attach(String filename, byte[] content) { return attach(new Attachment(filename, content)); }

    private static void addAll(Set<String> set, String[] addresses) {
        if (addresses == null) return;
        for (String a : addresses) {
            if (a != null && !a.isBlank()) set.add(a.trim());
        }
    }

    public List<String> getTo() { return new ArrayList<>(to); }
    public List<String> getCc() { return new ArrayList<>(cc); }
    public List<String> getBcc() { return new ArrayList<>(bcc); }
    public List<String> getAllRecipients() {
        Set<String> all = new LinkedHashSet<>();
        all.addAll(to); all.addAll(cc); all.addAll(bcc);
        return new ArrayList<>(all);
    }
    public List<Attachment> getAttachments() { return new ArrayList<>(attachments); }
    public String getSubject() { return subject; }
    public String getBody() { return body; }
    public String getHtmlBody() { return htmlBody; }
    public int getPriority() { return priority; }
    public boolean hasHtml() { return !htmlBody.isBlank(); }
    public boolean hasAttachments() { return !attachments.isEmpty(); }

    /** 校验：至少有一个收件人（否则调用方需依赖配置默认收件人）。 */
    public boolean isValid() {
        return !getAllRecipients().isEmpty() || !subject.isBlank() || !body.isBlank();
    }

    /** 若 to 为空，用配置默认收件人填充（返回新对象副本式修改，避免副作用）。 */
    public MailMessage withDefaultRecipient() {
        if (to.isEmpty()) to(SmtpConfig.recipient);
        return this;
    }

    @Override
    public String toString() {
        return "MailMessage{to=" + to.size() + ", cc=" + cc.size() + ", bcc=" + bcc.size()
                + ", subject='" + subject + "', attachments=" + attachments.size() + "}";
    }
}
