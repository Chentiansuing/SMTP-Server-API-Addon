package com.owner.smtpapi;

import com.owner.smtpapi.auth.SmtpAuth;
import com.owner.smtpapi.json.MiniJson;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * 双通道邮件发送实现（内部使用，不对外暴露）。
 *  - FORM_SUBMIT: JDK HttpClient POST 到 https://formsubmit.co/ajax/<收件人>
 *  - SMTP: 手写 SMTP 协议（SSL 465 / STARTTLS 587），避免 JavaMail 依赖。
 * 凭据绝不打印、不写日志。
 *
 * 1.1-alpha2: 富邮件（多收件人/CC/BCC/HTML/附件）。
 * 1.1-alpha3: 每步回复码校验与多行回复解析、信封 CRLF 防护。
 * 1.1-beta1: EHLO 能力解析 + AUTH PLAIN/LOGIN/XOAUTH2 协商；
 *            FormSubmit 附件与响应体校验；可分类的协议异常。
 */
final class SmtpSender {

    /** 带 SMTP 回复码与永久性标记的协议异常，供队列决定是否需要重试。 */
    static final class SmtpProtocolException extends IOException {
        final int code;
        final boolean permanent;

        SmtpProtocolException(int code, String message) {
            super("SMTP " + code + ": " + message);
            this.code = code;
            this.permanent = code >= 500 || SmtpAuth.isPermanentFailure(code);
        }
    }

    /** 给历史/回调用的简短错误标签，绝不含凭据或服务器细节。 */
    static String errorTag(Exception e) {
        if (e instanceof SmtpProtocolException pe) return "SMTP-" + pe.code;
        return e == null ? "unknown" : e.getClass().getSimpleName();
    }

    /** 供队列判断失败是否永久（不浪费重试次数）。 */
    static boolean isPermanent(Exception e) {
        return e instanceof SmtpProtocolException pe && pe.permanent;
    }

    /** 兼容旧接口：纯文本单收件人。 */
    static void send(String to, String subject, String body) throws Exception {
        send(new MailMessage().to(to).subject(subject).body(body));
    }

    /** 发送富邮件。 */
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

        // Beta 1: 附件不再静默丢弃；超限明确失败，避免发给用户一封"缺附件"的假成功邮件。
        List<MailMessage.Attachment> attachments = m.getAttachments();
        long totalBytes = 0;
        for (MailMessage.Attachment a : attachments) totalBytes += a.content.length;
        if (totalBytes > SmtpConfig.formsubmitMaxAttachmentBytes) {
            throw new IOException("FormSubmit attachment limit exceeded: " + totalBytes
                    + " > " + SmtpConfig.formsubmitMaxAttachmentBytes + " bytes");
        }

        StringBuilder json = new StringBuilder(256);
        json.append('{');
        json.append("\"_subject\":").append(MiniJson.quote(m.getSubject()));
        String body = m.getBody();
        if (!attachments.isEmpty()) {
            StringBuilder listing = new StringBuilder(body == null ? "" : body);
            if (listing.length() > 0) listing.append('\n');
            listing.append("\n--- 附件 ---");
            json.append(",\"_attachments\":[");
            for (int i = 0; i < attachments.size(); i++) {
                MailMessage.Attachment a = attachments.get(i);
                if (i > 0) json.append(',');
                json.append("{\"filename\":").append(MiniJson.quote(a.filename))
                    .append(",\"mime\":").append(MiniJson.quote(a.mimeType))
                    .append(",\"content\":").append(MiniJson.quote(Base64.getEncoder().encodeToString(a.content)))
                    .append('}');
                listing.append('\n').append(a.filename).append(" (").append(a.content.length).append(" B)");
            }
            json.append(']');
            body = listing.toString();
        }
        json.append(",\"message\":").append(MiniJson.quote(body));
        List<String> cc = m.getCc();
        if (!cc.isEmpty()) json.append(",\"_cc\":").append(MiniJson.quote(String.join(",", cc)));
        List<String> bcc = m.getBcc();
        if (!bcc.isEmpty()) json.append(",\"_bcc\":").append(MiniJson.quote(String.join(",", bcc)));
        if (m.hasHtml()) json.append(",\"_html\":").append(MiniJson.quote(m.getHtmlBody()));
        if (SmtpConfig.smtpFrom != null && !SmtpConfig.smtpFrom.isBlank()) {
            json.append(",\"_replyto\":").append(MiniJson.quote(SmtpConfig.smtpFrom));
        }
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
        // Beta 1: FormSubmit 的 ajax 接口可能返回 HTTP 200 但 {"success":false}；不能再当成成功。
        try {
            Object parsed = MiniJson.parse(resp.body());
            if (parsed instanceof Map<?, ?> map && map.containsKey("success")) {
                Object ok = map.get("success");
                if (!(ok instanceof Boolean b && b)) {
                    throw new IOException("FormSubmit rejected: " + MiniJson.str(map, "message", "unknown"));
                }
            }
        } catch (IllegalArgumentException ignored) {
            // 非 JSON 响应（部分代理/旧端点），按 HTTP 状态码判定。
        }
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
            String[] ehlo = expectReply(in, 250);
            SmtpAuth.Capabilities cap = SmtpAuth.parseEhlo(java.util.Arrays.asList(ehlo));

            if (!SmtpConfig.smtpSsl) {
                if (!cap.startTls) {
                    throw new SmtpProtocolException(454, "STARTTLS not advertised by server");
                }
                sendCmd(out, "STARTTLS");
                expect(in, 220);
                socket = sslFactory.createSocket(socket, SmtpConfig.smtpHost, SmtpConfig.smtpPort, true);
                socket.setSoTimeout(SmtpConfig.timeoutMs);
                in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
                // RFC 3207: TLS 握手后必须重新 EHLO，能力集合可能变化。
                sendCmd(out, "EHLO smtpserverapi");
                cap = SmtpAuth.parseEhlo(java.util.Arrays.asList(expectReply(in, 250)));
            }

            String mechanism = SmtpAuth.chooseMechanism(cap, SmtpConfig.smtpAuthMechanism,
                    SmtpConfig.smtpOAuth2Token != null && !SmtpConfig.smtpOAuth2Token.isBlank());
            if (mechanism == null) {
                throw new IOException("no supported SMTP AUTH mechanism");
            }
            authenticate(out, in, mechanism);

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

            // RFC 5322 邮件头（头字段地址做 CRLF 防护，主题已 base64 编码）
            out.write("From: " + headerAddress(from) + "\r\n");
            out.write("To: " + headerAddresses(m.getTo()) + "\r\n");
            List<String> cc = m.getCc();
            if (!cc.isEmpty()) out.write("Cc: " + headerAddresses(cc) + "\r\n");
            out.write("Subject: =?UTF-8?B?" + b64(m.getSubject()) + "?=\r\n");
            out.write("MIME-Version: 1.0\r\n");
            if (m.getPriority() > 0) out.write("X-Priority: 1 (Highest)\r\n");
            else if (m.getPriority() < 0) out.write("X-Priority: 5 (Lowest)\r\n");

            if (m.hasAttachments()) {
                String boundary = "----=_SSAA_" + Long.toHexString(System.nanoTime());
                String altBoundary = "----=_ALT_" + boundary;
                out.write("Content-Type: multipart/mixed; boundary=\"" + boundary + "\"\r\n");
                out.write("\r\n");
                out.write("--" + boundary + "\r\n");
                if (m.hasHtml()) {
                    out.write("Content-Type: multipart/alternative; boundary=\"" + altBoundary + "\"\r\n\r\n");
                    out.write("--" + altBoundary + "\r\n");
                    writeTextPart(out, m.getBody(), "text/plain");
                    out.write("--" + altBoundary + "\r\n");
                    writeTextPart(out, m.getHtmlBody(), "text/html");
                    out.write("--" + altBoundary + "--\r\n");
                } else {
                    writeTextPart(out, m.getBody(), "text/plain");
                }
                for (MailMessage.Attachment a : m.getAttachments()) {
                    out.write("--" + boundary + "\r\n");
                    String mime = sanitizeMime(a.mimeType);
                    out.write("Content-Type: " + mime + "; name=\"=?UTF-8?B?" + b64(a.filename) + "?=\"\r\n");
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

    private static void authenticate(BufferedWriter out, BufferedReader in, String mechanism) throws IOException {
        String user = SmtpConfig.smtpUser;
        String pass = SmtpConfig.smtpPassword;
        switch (mechanism) {
            case "PLAIN":
                sendCmd(out, "AUTH PLAIN");
                expect(in, 334);
                sendCmd(out, SmtpAuth.plainToken(user, pass));
                expect(in, 235);
                break;
            case "LOGIN":
                sendCmd(out, "AUTH LOGIN");
                expect(in, 334);
                sendCmd(out, b64(user));
                expect(in, 334);
                sendCmd(out, b64(pass));
                expect(in, 235);
                break;
            case "XOAUTH2":
                if (SmtpConfig.smtpOAuth2Token == null || SmtpConfig.smtpOAuth2Token.isBlank()) {
                    throw new IOException("XOAUTH2 selected but smtp.oauth2.token is empty");
                }
                sendCmd(out, "AUTH XOAUTH2 " + SmtpAuth.xoauth2Token(user, SmtpConfig.smtpOAuth2Token));
                String reply = readReply(in);
                int code = replyCode(reply);
                if (code == 334) {
                    // RFC 7628: 客户端发送空行以取消失败挑战，随后读取最终 535
                    sendCmd(out, "");
                    reply = readReply(in);
                    code = replyCode(reply);
                }
                if (code != 235) throw new SmtpProtocolException(code, "XOAUTH2 authentication failed");
                break;
            default:
                throw new IOException("unsupported AUTH mechanism: " + mechanism);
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
        String[] lines = readReplyLines(in);
        return lines[lines.length - 1];
    }

    /** Read all lines of a full SMTP reply (including the final line). */
    static String[] readReplyLines(BufferedReader in) throws IOException {
        List<String> lines = new ArrayList<>(4);
        String line = in.readLine();
        if (line == null) throw new IOException("SMTP connection closed");
        lines.add(line);
        while (line.length() >= 4 && line.charAt(3) == '-' && Character.isDigit(line.charAt(0))) {
            line = in.readLine();
            if (line == null) throw new IOException("SMTP connection closed mid-reply");
            lines.add(line);
        }
        return lines.toArray(new String[0]);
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
        expectReply(in, code, alt);
    }

    private static String[] expectReply(BufferedReader in, int code) throws IOException {
        return expectReply(in, code, code);
    }

    private static String[] expectReply(BufferedReader in, int code, int alt) throws IOException {
        String[] lines = readReplyLines(in);
        int got = replyCode(lines[lines.length - 1]);
        if (got != code && got != alt) {
            throw new SmtpProtocolException(got, "expected " + code + ", got "
                    + (got < 0 ? "invalid reply" : String.valueOf(got)));
        }
        return lines;
    }

    /** Reject CRLF injection in envelope addresses. */
    private static void safeAddress(String a) throws IOException {
        if (a == null || a.isBlank() || a.indexOf('\r') >= 0 || a.indexOf('\n') >= 0) {
            throw new IOException("invalid SMTP address");
        }
    }

    private static String headerAddress(String a) throws IOException {
        safeAddress(a);
        return a;
    }

    private static String headerAddresses(List<String> list) throws IOException {
        List<String> out = new ArrayList<>();
        for (String a : list) out.add(headerAddress(a));
        return String.join(", ", out);
    }

    private static String sanitizeMime(String mime) {
        if (mime == null || mime.isBlank()) return "application/octet-stream";
        return mime.replace("\r", "").replace("\n", "");
    }

    private SmtpSender() {}
}
