package com.owner.smtpapi;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

/**
 * 双通道邮件发送实现（内部使用，不对外暴露）。
 *  - FORM_SUBMIT: JDK HttpClient POST 到 https://formsubmit.co/ajax/<收件人>
 *  - SMTP: 手写 SMTP 协议（SSL 465 / STARTTLS 587），避免 JavaMail 依赖。
 * 凭据绝不打印、不写日志。
 */
final class SmtpSender {

    /** 真正执行一次发送，成功返回 true，失败抛异常由上层回调捕获。 */
    static void send(String to, String subject, String body) throws Exception {
        String mode = SmtpConfig.mode;
        if ("smtp".equals(mode)) {
            sendSmtp(to, subject, body);
        } else {
            sendFormSubmit(to, subject, body);
        }
    }

    // ——————————————————— FormSubmit 免密中继 ———————————————————
    private static void sendFormSubmit(String to, String subject, String body) throws Exception {
        String endpoint = SmtpConfig.formsubmitEndpoint + to;
        // 构造 JSON（手动转义，避免引入 Gson 依赖）
        String json = "{\"_subject\":" + jsonEscape(subject)
                + ",\"message\":" + jsonEscape(body) + "}";

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(SmtpConfig.timeoutMs))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofMillis(SmtpConfig.timeoutMs))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        int code = resp.statusCode();
        if (code < 200 || code >= 300) {
            throw new IOException("FormSubmit HTTP " + code);
        }
    }

    private static String jsonEscape(String s) {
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
    private static void sendSmtp(String to, String subject, String body) throws Exception {
        if (SmtpConfig.smtpUser.isEmpty() || SmtpConfig.smtpPassword.isEmpty()) {
            throw new IOException("SMTP mode requires smtp.user and smtp.password");
        }
        String from = SmtpConfig.smtpFrom.isEmpty() ? SmtpConfig.smtpUser : SmtpConfig.smtpFrom;
        javax.net.ssl.SSLSocketFactory sslFactory =
                (javax.net.ssl.SSLSocketFactory) javax.net.ssl.SSLSocketFactory.getDefault();

        // 主连接：SSL(465) 直接建 SSLSocket；STARTTLS(587) 先建明文 socket
        Socket socket = SmtpConfig.smtpSsl
                ? sslFactory.createSocket(SmtpConfig.smtpHost, SmtpConfig.smtpPort)
                : new Socket(SmtpConfig.smtpHost, SmtpConfig.smtpPort);
        socket.setSoTimeout(SmtpConfig.timeoutMs);

        try {
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            BufferedWriter out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));

            readReply(in);                       // 220 greeting
            sendCmd(out, "EHLO smtpserverapi");  // 250
            readReply(in);

            if (!SmtpConfig.smtpSsl) {
                // 587 端口：STARTTLS 升级（autoClose=true 会自动关闭底层明文 socket）
                sendCmd(out, "STARTTLS");
                readReply(in);
                socket = sslFactory.createSocket(socket, SmtpConfig.smtpHost, SmtpConfig.smtpPort, true);
                socket.setSoTimeout(SmtpConfig.timeoutMs);
                in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
                sendCmd(out, "EHLO smtpserverapi");
                readReply(in);
            }

            sendCmd(out, "AUTH LOGIN");
            readReply(in);
            sendCmd(out, b64(SmtpConfig.smtpUser));
            readReply(in);
            sendCmd(out, b64(SmtpConfig.smtpPassword));
            readReply(in);

            sendCmd(out, "MAIL FROM:<" + from + ">");
            readReply(in);
            sendCmd(out, "RCPT TO:<" + to + ">");
            readReply(in);
            sendCmd(out, "DATA");
            readReply(in);

            // RFC 5322 邮件头 + 正文（subject 做 base64 编码支持中文）
            out.write("From: " + from + "\r\n");
            out.write("To: " + to + "\r\n");
            out.write("Subject: =?UTF-8?B?" + b64(subject) + "?=\r\n");
            out.write("MIME-Version: 1.0\r\n");
            out.write("Content-Type: text/plain; charset=UTF-8\r\n");
            out.write("Content-Transfer-Encoding: base64\r\n");
            out.write("\r\n");
            // 正文按 76 字符折行 base64
            String encoded = b64(body);
            for (int i = 0; i < encoded.length(); i += 76) {
                out.write(encoded, i, Math.min(76, encoded.length() - i));
                out.write("\r\n");
            }
            out.write(".\r\n");
            out.flush();
            readReply(in);

            sendCmd(out, "QUIT");
            // 不等待 QUIT 回复
        } finally {
            try { socket.close(); } catch (Exception ignored) {}
        }
    }

    private static String b64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static void sendCmd(BufferedWriter out, String cmd) throws IOException {
        out.write(cmd + "\r\n");
        out.flush();
    }

    /** 读取以单行状态码开头的回复（简化：只读第一行） */
    private static String readReply(BufferedReader in) throws IOException {
        String line = in.readLine();
        if (line == null) throw new IOException("SMTP connection closed");
        return line;
    }

    private SmtpSender() {}
}
