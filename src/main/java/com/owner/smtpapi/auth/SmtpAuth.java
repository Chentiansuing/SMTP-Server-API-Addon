package com.owner.smtpapi.auth;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 1.1 Beta 1 —— SMTP EHLO 能力解析与 AUTH 机制协商。
 *
 * <p>alpha 时代无条件发送 {@code AUTH LOGIN}，在只提供 PLAIN 或要求
 * XOAUTH2 的服务器上直接 535 失败。本类按 RFC 4954 / RFC 4616 / RFC 7628
 * 解析 EHLO 多行响应，选择服务器实际支持的认证机制。</p>
 *
 * @since 1.1-beta1
 */
public final class SmtpAuth {

    /** EHLO 响应中声明的服务器能力。 */
    public static final class Capabilities {
        public final Set<String> authMechanisms;
        public final boolean startTls;
        public final boolean pipelining;
        public final long maxMessageSize;

        public Capabilities(Set<String> auth, boolean startTls, boolean pipelining, long maxSize) {
            this.authMechanisms = Collections.unmodifiableSet(auth);
            this.startTls = startTls;
            this.pipelining = pipelining;
            this.maxMessageSize = maxSize;
        }

        public boolean supports(String mechanism) {
            return authMechanisms.contains(mechanism.toUpperCase(Locale.ROOT));
        }
    }

    /** 解析完整 EHLO 回复行（每行形如 {@code 250-...} 或 {@code 250 ...}）。 */
    public static Capabilities parseEhlo(List<String> lines) {
        Set<String> auth = new LinkedHashSet<>();
        boolean startTls = false, pipelining = false;
        long maxSize = -1;
        if (lines == null) return new Capabilities(auth, false, false, -1);
        for (String raw : lines) {
            if (raw == null || raw.length() < 4) continue;
            String line = raw.substring(4).trim();
            String upper = line.toUpperCase(Locale.ROOT);
            if (upper.equals("STARTTLS")) startTls = true;
            else if (upper.equals("PIPELINING")) pipelining = true;
            else if (upper.startsWith("SIZE ")) {
                try { maxSize = Long.parseLong(line.substring(5).trim()); } catch (Exception ignored) {}
            } else if (upper.startsWith("AUTH ")) {
                String[] parts = line.substring(5).trim().split("\\s+");
                for (String p : parts) {
                    if (!p.isEmpty()) auth.add(p.toUpperCase(Locale.ROOT));
                }
            } else if (upper.startsWith("AUTH=")) {
                String[] parts = line.substring(5).trim().split("\\s+");
                for (String p : parts) {
                    if (!p.isEmpty()) auth.add(p.toUpperCase(Locale.ROOT));
                }
            }
        }
        return new Capabilities(auth, startTls, pipelining, maxSize);
    }

    /**
     * 选择认证机制，返回大写名称（XOAUTH2 / PLAIN / LOGIN），无可用机制时返回 null。
     *
     * @param configured auto / plain / login / xoauth2（大小写不敏感）
     * @param hasOAuth2Token 是否配置了 OAuth2 Bearer token
     */
    public static String chooseMechanism(Capabilities cap, String configured, boolean hasOAuth2Token) {
        String pref = configured == null ? "auto" : configured.trim().toLowerCase(Locale.ROOT);
        boolean advertised = cap != null && !cap.authMechanisms.isEmpty();
        if (!pref.equals("auto")) {
            String want = pref.toUpperCase(Locale.ROOT);
            if (want.equals("XOAUTH2") && !hasOAuth2Token) return null;
            if (advertised && !cap.supports(want)) return null;
            return want;
        }
        if (cap != null) {
            if (hasOAuth2Token && cap.supports("XOAUTH2")) return "XOAUTH2";
            if (cap.supports("PLAIN")) return "PLAIN";
            if (cap.supports("LOGIN")) return "LOGIN";
            if (advertised) return null; // 服务器声明了 AUTH 但没有我们支持的机制
        }
        // 老服务器未通告 AUTH 行时回退 LOGIN，保持与 alpha 行为兼容
        return "LOGIN";
    }

    /** RFC 4616: AUTH PLAIN 的 base64 凭证（\0user\0password）。 */
    public static String plainToken(String user, String password) {
        String raw = "\0" + nullSafe(user) + "\0" + nullSafe(password);
        return Base64.getEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** RFC 7628: XOAUTH2 的 base64 凭证。 */
    public static String xoauth2Token(String user, String bearer) {
        String raw = "user=" + nullSafe(user) + "\u0001auth=Bearer " + nullSafe(bearer) + "\u0001\u0001";
        return Base64.getEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** 认证/信封层的永久失败码（重试无意义，应立即终止并回调失败）。 */
    public static boolean isPermanentFailure(int code) {
        return code == 530 || code == 532 || code == 534 || code == 535
                || code == 550 || code == 551 || code == 552 || code == 553;
    }

    private static String nullSafe(String s) { return s == null ? "" : s; }

    private SmtpAuth() {}
}
