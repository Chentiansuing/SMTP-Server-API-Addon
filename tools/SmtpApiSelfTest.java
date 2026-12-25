package com.owner.smtpapi;

import com.owner.smtpapi.auth.SmtpAuth;
import com.owner.smtpapi.json.MiniJson;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** 1.1 Beta 1 纯 Java 自测：不依赖 Minecraft/Fabric，验证核心与生产级增强。 */
public final class SmtpApiSelfTest {

    private static int passed = 0;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("FAILED: " + name);
        passed++;
        System.out.println("PASS: " + name);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== API version ==");
        check("API version 1.1", "1.1".equals(SmtpApi.API_VERSION));
        check("API revision 4", "4".equals(SmtpApi.API_REVISION));
        check("API stage Beta 1", "Beta 1".equals(SmtpApi.API_STAGE));

        System.out.println("== SMTP reply parsing (alpha3 regression) ==");
        check("reply code 250", SmtpSender.replyCode("250 OK") == 250);
        check("reply code 354", SmtpSender.replyCode("354 End data") == 354);
        check("reply code malformed", SmtpSender.replyCode("bad") == -1);
        check("error reply code", SmtpSender.replyCode("535 auth failed") == 535);

        BufferedReader multiline = new BufferedReader(new StringReader(
                "250-smtp.example\r\n250-AUTH LOGIN PLAIN\r\n250 OK\r\n"));
        check("multiline reply consumes all lines", "250 OK".equals(SmtpSender.readReply(multiline)));
        check("multiline reply drained", multiline.readLine() == null);

        BufferedReader ehloReader = new BufferedReader(new StringReader(
                "250-smtp.example\r\n250-SIZE 35882577\r\n250-STARTTLS\r\n250-AUTH PLAIN LOGIN XOAUTH2\r\n250 PIPELINING\r\n"));
        String[] ehloLines = SmtpSender.readReplyLines(ehloReader);
        check("readReplyLines returns all lines", ehloLines.length == 5);
        check("readReplyLines final line", "250 PIPELINING".equals(ehloLines[4]));

        System.out.println("== MiniJson strict parser ==");
        String tricky = "引号\" 反斜杠\\ 换行\n 制表\t 中文喵 <b>&\"'";
        String wrapped = MiniJson.quote(tricky);
        Object parsed = MiniJson.parse("[{\"text\":" + wrapped + ",\"n\":42,\"ok\":true,\"arr\":[\"a\",\"b\"]}]");
        check("MiniJson parses array", parsed instanceof List<?> && ((List<?>) parsed).size() == 1);
        @SuppressWarnings("unchecked")
        Map<String, Object> obj = (Map<String, Object>) ((List<?>) parsed).get(0);
        check("MiniJson roundtrip escapes", tricky.equals(MiniJson.str(obj, "text", "")));
        check("MiniJson integer", MiniJson.integer(obj, "n", -1) == 42);
        check("MiniJson boolean", MiniJson.boolOr(obj, "ok", false));
        check("MiniJson array field", MiniJson.array(obj, "arr").size() == 2);
        boolean badJson = false;
        try { MiniJson.parse("{\"a\":\"unterminated}"); } catch (IllegalArgumentException e) { badJson = true; }
        check("MiniJson rejects malformed", badJson);
        check("MiniJson unicode escape", "A\u4e2d".equals(MiniJson.parse("\"A\\u4e2d\"")));

        System.out.println("== EHLO capabilities & AUTH negotiation ==");
        SmtpAuth.Capabilities cap = SmtpAuth.parseEhlo(Arrays.asList(ehloLines));
        check("EHLO parses AUTH mechanisms", cap.supports("PLAIN") && cap.supports("LOGIN") && cap.supports("XOAUTH2"));
        check("EHLO parses STARTTLS", cap.startTls);
        check("EHLO parses PIPELINING", cap.pipelining);
        check("EHLO parses SIZE", cap.maxMessageSize == 35882577L);
        check("auto prefers PLAIN without OAuth2", "PLAIN".equals(SmtpAuth.chooseMechanism(cap, "auto", false)));
        check("auto prefers XOAUTH2 with token", "XOAUTH2".equals(SmtpAuth.chooseMechanism(cap, "auto", true)));
        check("explicit LOGIN", "LOGIN".equals(SmtpAuth.chooseMechanism(cap, "login", false)));
        check("explicit XOAUTH2 needs token", SmtpAuth.chooseMechanism(cap, "xoauth2", false) == null);
        check("unsupported mechanism rejected", SmtpAuth.chooseMechanism(cap, "cram-md5", false) == null);
        check("legacy server falls back to LOGIN",
                "LOGIN".equals(SmtpAuth.chooseMechanism(SmtpAuth.parseEhlo(List.of("250 old.server")), "auto", false)));
        check("PLAIN token format",
                "\0user@x.com\0secret".equals(new String(Base64.getDecoder().decode(SmtpAuth.plainToken("user@x.com", "secret")), StandardCharsets.UTF_8)));
        check("XOAUTH2 token format",
                "user=a@x.com\u0001auth=Bearer tok\u0001\u0001".equals(new String(Base64.getDecoder().decode(SmtpAuth.xoauth2Token("a@x.com", "tok")), StandardCharsets.UTF_8)));
        check("permanent 535", SmtpAuth.isPermanentFailure(535));
        check("permanent 550", SmtpAuth.isPermanentFailure(550));
        check("transient 421", !SmtpAuth.isPermanentFailure(421));
        SmtpSender.SmtpProtocolException pe = new SmtpSender.SmtpProtocolException(535, "auth failed");
        check("protocol exception permanent", SmtpSender.isPermanent(pe));
        check("protocol exception errorTag", "SMTP-535".equals(SmtpSender.errorTag(pe)));

        System.out.println("== Templates & config validation ==");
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
        SmtpConfig.smtpAuthMechanism = "xoauth2";
        SmtpConfig.smtpOAuth2Token = "";
        check("config check detects missing oauth2 token", SmtpApi.checkConfig() != null);
        SmtpConfig.smtpAuthMechanism = "bogus";
        check("config check detects unknown mechanism", SmtpApi.checkConfig() != null);
        SmtpConfig.smtpAuthMechanism = "auto";
        SmtpConfig.mode = "formsubmit";
        SmtpConfig.recipient = "test@example.com";
        check("config check passes formsubmit", SmtpApi.checkConfig() == null);
        SmtpConfig.recipient = "not-an-email";
        check("config check rejects invalid recipient", SmtpApi.checkConfig() != null);
        SmtpConfig.recipient = "test@example.com";

        System.out.println("== Full message persistence & queue restore ==");
        Path dir = Paths.get("config");
        Files.createDirectories(dir);
        byte[] att = "hello attachment \"quoted\"\n".getBytes(StandardCharsets.UTF_8);
        String attB64 = Base64.getEncoder().encodeToString(att);
        String bodyWithQuotes = "line one \"quoted\"\nline two \\ end";
        String queueJson = "[{\"id\":\"abcd1234\",\"to\":\"a@b.com\",\"subject\":\"hello \\\"world\\\"\","
                + "\"attempts\":2,\"message\":{\"to\":[\"a@b.com\"],\"cc\":[\"c@b.com\"],\"bcc\":[\"d@b.com\"],"
                + "\"subject\":\"hello \\\"world\\\"\",\"body\":" + MiniJson.quote(bodyWithQuotes) + ","
                + "\"htmlBody\":\"<b>hi</b>\",\"priority\":1,"
                + "\"attachments\":[{\"filename\":\"log.txt\",\"mime\":\"text/plain\",\"content\":\"" + attB64 + "\"}]}}]\n";
        Files.write(dir.resolve("smtp-queue.json"), queueJson.getBytes(StandardCharsets.UTF_8));
        MailQueue queue = MailQueue.instance();
        queue.stop(); // 纯持久化测试不启动网络 worker
        int before = queue.pendingCount();
        queue.loadQueue();
        check("queue restored from disk", queue.pendingCount() == before + 1);
        queue.loadQueue(); // 重复恢复必须去重
        check("duplicate loadQueue is idempotent", queue.pendingCount() == before + 1);
        SendRecord restored = queue.findById("abcd1234");
        check("queue restored record id", restored != null);
        check("queue restored body with quotes", restored != null && restored.message != null
                && bodyWithQuotes.equals(restored.message.getBody()));
        check("queue restored cc", restored.message.getCc().equals(List.of("c@b.com")));
        check("queue restored bcc", restored.message.getBcc().equals(List.of("d@b.com")));
        check("queue restored html", "<b>hi</b>".equals(restored.message.getHtmlBody()));
        check("queue restored priority", restored.message.getPriority() == 1);
        check("queue restored attempts", restored.attempts == 2);
        check("queue restored attachment bytes", restored.message.hasAttachments()
                && Arrays.equals(att, restored.message.getAttachments().get(0).content));
        String saved = Files.readString(dir.resolve("smtp-queue.json"));
        check("queue persisted id and escaped body", saved.contains("abcd1234") && saved.contains("\\\"quoted\\\""));
        check("queue persisted attachment", saved.contains(attB64));
        check("cancel nonexistent id returns false", !SmtpApi.cancel("does-not-exist"));

        System.out.println("ALL PASS: " + passed + " checks");
    }

    private SmtpApiSelfTest() {}
}
