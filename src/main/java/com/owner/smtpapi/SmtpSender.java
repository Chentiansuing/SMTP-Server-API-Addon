package com.owner.smtpapi;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;

/**
 * 双通道邮件发送实现（内部使用，不对外暴露）。
 *  - FORM_SUBMIT: JDK HttpClient POST 到 https://formsubmit.co/ajax/<收件人>
 *  - SMTP: 手写 SMTP 协议（SSL 465 / STARTTLS 587），避免 JavaMail 依赖。
 * 凭据绝不打印、不写日志。
 *
 * 1.1-alpha2: 支持富邮件（多收件人/CC/BCC/HTML/附件）。
 */
final class SmtpSender {

    /** 兼容旧接口：纯文本单收件人。 */
    static void send(String to, String subject, String body) throws Exception {
        send(new MailMessage().to(to).subject(subject).body(body));
    }

    /** 1.1-alpha2: 发送富邮件。 */
    static void send(MailMessage msg) throws Exception {
        MailMessage m = msg == null ? new MailMessage() : msg;
        if (m.getAllRecipients().isEmpty()) m.to(SmtpConfig.recipient);
        String mode = SmtpConfig.mode;
        if ("smtp".equals(mode)) {
            sendSmtp(m);
        } else {
            sendFormSubmit(m);
        }
    }

    // ——————————————————— FormSubmit 免密中继 ———————————————————
    private static void sendFormSubmit(MailMessage m) throws Exception {
        String to = String.join(",", m.getTo());
        if (to.isEmpty()) to = m.getAllRecipients().isEmpty() ? SmtpConfig.recipient : m.getAllRecipients().get(0);
        String endpoint = SmtpConfig.formsubmitEndpoint + to;

        // 构造 JSON（手动转义，避免引入 Gson 依赖）
        StringBuilder json = new StringBuilder(256);
        json.append('{');
        json.append("\"_subject\":").append(jsonEscape(m.getSubject()));
        json.append(",\"message\":").append(jsonEscape(m.getBody()));
        // FormSubmit 支持 _cc / _replyto 等字段
        List<String> cc = m.getCc();
        if (!cc.isEmpty()) json.append(",\"_cc\":").append(jsonEscape(String.join(",", cc)));
        if (m.hasHtml()) json.append(",\"_html\":").append(jsonEscape(m.getHtmlBody()));
        json.append('}');

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(SmtpConfig.timeoutMs))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofMillis(SmtpConfig.timeoutMs))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.toString(), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        int code = resp.statusCode();
        if (code < 200 || code >= 300) {
            throw new IOException("FormSubmit HTTP " + code);
        }
    }

    private static String jsonEscape(String s) {
        if (s == null) s = "";
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':  sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.toString();
    }

    // ——————————————————— 标准 SMTP ———————————————————
    private static void sendSmtp(MailMessage m) throws Exception {
        if (SmtpConfig.smtpUser.isEmpty() || SmtpConfig.smtpPassword.isEmpty()) {
            throw new IOException("SMTP mode requires smtp.user and smtp.password");
        }
        String from = SmtpConfig.smtpFrom.isEmpty() ? SmtpConfig.smtpUser : SmtpConfig.smtpFrom;
        javax.net.ssl.SSLSocketFactory sslFactory =
                (javax.net.ssl.SSLSocketFactory) javax.net.ssl.SSLSocketFactory.getDefault();

        Socket socket = SmtpConfig.smtpSsl
                ? sslFactory.createSocket(SmtpConfig.smtpHost, SmtpConfig.smtpPort)
                : new Socket(SmtpConfig.smtpHost, SmtpConfig.smtpPort);
        socket.setSoTimeout(SmtpConfig.timeoutMs);

        try {
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            BufferedWriter out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));

            expect(in, 220);
            sendCmd(out, "EHLO smtpserverapi");
            expect(in, 250);

            if (!SmtpConfig.smtpSsl) {
                sendCmd(out, "STARTTLS");
                expect(in, 220);
                socket = sslFactory.createSocket(socket, SmtpConfig.smtpHost, SmtpConfig.smtpPort, true);
                socket.setSoTimeout(SmtpConfig.timeoutMs);
                in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
                sendCmd(out, "EHLO smtpserverapi");
                expect(in, 250);
            }

            sendCmd(out, "AUTH LOGIN");
            expect(in, 334);
            sendCmd(out, b64(SmtpConfig.smtpUser));
            expect(in, 334);
            sendCmd(out, b64(SmtpConfig.smtpPassword));
            expect(in, 235);

            safeAddress(from);
            sendCmd(out, "MAIL FROM:<" + from + ">");
            expect(in, 250);
            // 所有收件人（To/Cc/Bcc）逐个 RCPT
            for (String rcpt : m.getAllRecipients()) {
                safeAddress(rcpt);
                sendCmd(out, "RCPT TO:<" + rcpt + ">");
                expect(in, 250, 251);
            }
            sendCmd(out, "DATA");
            expect(in, 354);

            // RFC 5322 邮件头
            out.write("From: " + from + "\r\n");
            out.write("To: " + String.join(", ", m.getTo()) + "\r\n");
            List<String> cc = m.getCc();
            if (!cc.isEmpty()) out.write("Cc: " + String.join(", ", cc) + "\r\n");
            out.write("Subject: =?UTF-8?B?" + b64(m.getSubject()) + "?=\r\n");
            out.write("MIME-Version: 1.0\r\n");
            if (m.getPriority() > 0) out.write("X-Priority: 1 (Highest)\r\n");
            else if (m.getPriority() < 0) out.write("X-Priority: 5 (Lowest)\r\n");

            if (m.hasAttachments()) {
                String boundary = "----=_SSAA_" + Long.toHexString(System.nanoTime());
                out.write("Content-Type: multipart/mixed; boundary=\"" + boundary + "\"\r\n");
                out.write("\r\n");
                // part 1: 正文（text + 可选 html 走 alternative）
                out.write("--" + boundary + "\r\n");
                if (m.hasHtml()) {
                    out.write("Content-Type: multipart/alternative; boundary=\"----=_ALT_" + boundary + "\"\r\n\r\n");
                    out.write("----=_ALT_" + boundary + "\r\n");
                    writeTextPart(out, m.getBody(), "text/plain");
                    out.write("----=_ALT_" + boundary + "\r\n");
                    writeTextPart(out, m.getHtmlBody(), "text/html");
                    out.write("----=_ALT_" + boundary + "--\r\n");
                } else {
                    writeTextPart(out, m.getBody(), "text/plain");
                }
                // parts 2..n: 附件
                for (MailMessage.Attachment a : m.getAttachments()) {
                    out.write("--" + boundary + "\r\n");
                    out.write("Content-Type: " + a.mimeType + "; name=\"=?UTF-8?B?" + b64(a.filename) + "?=\"\r\n");
                    out.write("Content-Transfer-Encoding: base64\r\n");
                    out.write("Content-Disposition: attachment; filename=\"=?UTF-8?B?" + b64(a.filename) + "?=\"\r\n");
                    out.write("\r\n");
                    writeBase64(out, Base64.getEncoder().encode(a.content));
                }
                out.write("--" + boundary + "--\r\n");
            } else if (m.hasHtml()) {
                String boundary = "----=_ALT_" + Long.toHexString(System.nanoTime());
                out.write("Content-Type: multipart/alternative; boundary=\"" + boundary + "\"\r\n\r\n");
                out.write("--" + boundary + "\r\n");
                writeTextPart(out, m.getBody(), "text/plain");
                out.write("--" + boundary + "\r\n");
                writeTextPart(out, m.getHtmlBody(), "text/html");
                out.write("--" + boundary + "--\r\n");
            } else {
                out.write("Content-Type: text/plain; charset=UTF-8\r\n");
                out.write("Content-Transfer-Encoding: base64\r\n");
                out.write("\r\n");
                writeBase64(out, Base64.getEncoder().encode(m.getBody().getBytes(StandardCharsets.UTF_8)));
            }
            out.write(".\r\n");
            out.flush();
            expect(in, 250);

            try { sendCmd(out, "QUIT"); expect(in, 221); } catch (Exception ignored) {}
        } finally {
            try { socket.close(); } catch (Exception ignored) {}
        }
    }

    private static void writeTextPart(BufferedWriter out, String text, String mime) throws IOException {
        out.write("Content-Type: " + mime + "; charset=UTF-8\r\n");
        out.write("Content-Transfer-Encoding: base64\r\n");
        out.write("\r\n");
        writeBase64(out, Base64.getEncoder().encode(text.getBytes(StandardCharsets.UTF_8)));
    }

    /** base64 按 76 字符折行（RFC 2045）。 */
    private static void writeBase64(BufferedWriter out, byte[] encoded) throws IOException {
        int len = encoded.length;
        for (int i = 0; i < len; i += 76) {
            out.write(new String(encoded, i, Math.min(76, len - i), StandardCharsets.US_ASCII));
            out.write("\r\n");
        }
    }

    private static String b64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static void sendCmd(BufferedWriter out, String cmd) throws IOException {
        out.write(cmd + "\r\n");
        out.flush();
    }

    /** Read a full SMTP reply (multi-line 250-...); returns the final line. */
    static String readReply(BufferedReader in) throws IOException {
        String line = in.readLine();
        if (line == null) throw new IOException("SMTP connection closed");
        String last = line;
        while (last.length() >= 4 && last.charAt(3) == '-' && Character.isDigit(last.charAt(0))) {
            last = in.readLine();
            if (last == null) throw new IOException("SMTP connection closed mid-reply");
        }
        return last;
    }

    /** Parse the 3-digit SMTP status code; -1 when malformed. */
    static int replyCode(String line) {
        if (line == null || line.length() < 3) return -1;
        try { return Integer.parseInt(line.substring(0, 3)); }
        catch (Exception e) { return -1; }
    }

    private static void expect(BufferedReader in, int code) throws IOException {
        expect(in, code, code);
    }

    private static void expect(BufferedReader in, int code, int alt) throws IOException {
        String reply = readReply(in);
        int got = replyCode(reply);
        if (got != code && got != alt) {
            throw new IOException("SMTP expected " + code + ", got " + (got < 0 ? "invalid reply" : String.valueOf(got)));
        }
    }

    /** Reject CRLF injection in envelope addresses. */
    private static void safeAddress(String a) throws IOException {
        if (a == null || a.isBlank() || a.indexOf('\r') >= 0 || a.indexOf('\n') >= 0) {
            throw new IOException("invalid SMTP address");
        }
    }

    private SmtpSender() {}
}
