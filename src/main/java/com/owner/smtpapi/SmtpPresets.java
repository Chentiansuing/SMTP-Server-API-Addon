package com.owner.smtpapi;

/**
 * 1.1-alpha1 — 常见邮箱服务商 SMTP 预设。
 * 一键填入 host/port/ssl，降低玩家配置门槛。
 */
public final class SmtpPresets {

    public static final class Preset {
        public final String name;
        public final String host;
        public final int port;
        public final boolean ssl;
        public final String note;

        Preset(String name, String host, int port, boolean ssl, String note) {
            this.name = name; this.host = host; this.port = port; this.ssl = ssl; this.note = note;
        }
    }

    /** 顺序即 GUI 中循环顺序。 */
    public static final Preset[] ALL = {
        new Preset("网易 163", "smtp.163.com", 465, true, "需在邮箱设置开启 SMTP 并获取授权码"),
        new Preset("网易 yeah.net", "smtp.yeah.net", 465, true, "需在邮箱设置开启 SMTP 并获取授权码"),
        new Preset("网易 126", "smtp.126.com", 465, true, "需在邮箱设置开启 SMTP 并获取授权码"),
        new Preset("QQ 邮箱", "smtp.qq.com", 465, true, "需在设置→账户开启 SMTP 并获取授权码"),
        new Preset("Gmail", "smtp.gmail.com", 465, true, "需开启两步验证并使用应用专用密码"),
        new Preset("Outlook / Hotmail", "smtp.office365.com", 587, false, "587 走 STARTTLS，用账户密码"),
        new Preset("腾讯企业邮", "smtp.exmail.qq.com", 465, true, "用企业邮箱账户密码"),
    };

    /** 按名字找预设，找不到返回 null。 */
    public static Preset find(String name) {
        for (Preset p : ALL) if (p.name.equals(name)) return p;
        return null;
    }

    /** 把预设应用到当前运行配置（不改磁盘，调用方自行 save）。 */
    public static void apply(Preset p) {
        if (p == null) return;
        SmtpConfig.smtpHost = p.host;
        SmtpConfig.smtpPort = p.port;
        SmtpConfig.smtpSsl = p.ssl;
    }

    private SmtpPresets() {}
}
