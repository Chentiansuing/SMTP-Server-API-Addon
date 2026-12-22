package com.owner.smtpapi;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

/** 1.1-alpha3 纯 Java 自测：不依赖 Minecraft/Fabric，验证核心逻辑。 */
public final class SmtpApiSelfTest {

    private static int passed = 0;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("FAILED: " + name);
        passed++;
        System.out.println("PASS: " + name);
    }

    public static void main(String[] args) throws Exception {
        check("reply code 250", SmtpSender.replyCode("250 OK") == 250);
        check("reply code 354", SmtpSender.replyCode("354 End data") == 354);
        check("reply code malformed", SmtpSender.replyCode("bad") == -1);

        BufferedReader multiline = new BufferedReader(new StringReader(
                "250-smtp.example\r\n250-AUTH LOGIN PLAIN\r\n250 OK\r\n"));
        check("multiline reply consumes all lines", "250 OK".equals(SmtpSender.readReply(multiline)));
        check("multiline reply drained", multiline.readLine() == null);
        check("error reply code", SmtpSender.replyCode("535 auth failed") == 535);

        Map<String, String> vars = Map.of("u", "<b>&\"'", "mod", "SCT");
        check("html escape", MailTemplate.replaceEscaped("{{u}}", vars).equals("&lt;b&gt;&amp;&quot;&#39;"));
        check("raw triple braces", MailTemplate.replaceEscaped("{{{u}}}", vars).equals("<b>&\"'"));
        check("missing variable kept", MailTemplate.replaceEscaped("{{missing}}", vars).equals("{{missing}}"));

        List<MailMessage> batch = MailTemplate.renderBatch(MailTemplate.NOTIFY,
                List.of(Map.of("title", "A", "message", "a"), Map.of("title", "B", "message", "b")));
        check("batch render size", batch.size() == 2);
        check("batch render content", batch.get(1).getSubject().contains("B"));

        SmtpConfig.mode = "smtp";
        SmtpConfig.smtpUser = "";
        SmtpConfig.smtpPassword = "";
        check("config check detects missing smtp credentials", SmtpApi.checkConfig() != null);
        SmtpConfig.mode = "formsubmit";
        SmtpConfig.recipient = "test@example.com";
        check("config check passes formsubmit", SmtpApi.checkConfig() == null);

        Path dir = Paths.get("config");
        Files.createDirectories(dir);
        Files.write(dir.resolve("smtp-queue.json"),
                ("[{\"id\":\"abcd1234\",\"to\":\"a@b.com\",\"subject\":\"hello\","
                        + "\"body\":\"line one\",\"attempts\":2}]\n").getBytes(StandardCharsets.UTF_8));
        MailQueue queue = MailQueue.instance();
        int before = queue.pendingCount();
        queue.loadQueue();
        check("queue restored from disk", queue.pendingCount() == before + 1);
        SendRecord restored = queue.getPending().get(0);
        check("queue restored body", restored.message != null && "line one".equals(restored.message.getBody()));
        check("queue restored attempts", restored.attempts == 2);
        check("queue persisted id", Files.readString(dir.resolve("smtp-queue.json")).contains("abcd1234"));

        System.out.println("ALL PASS: " + passed + " checks");
    }

    private SmtpApiSelfTest() {}
}
