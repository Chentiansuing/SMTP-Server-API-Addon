package com.owner.smtpapi;

import net.fabricmc.api.ModInitializer;

/** 前置库入口：加载配置，暴露 SmtpApi 供其他模组调用。 */
public final class SmtpApiMod implements ModInitializer {
    @Override
    public void onInitialize() {
        SmtpConfig.load();
        // 1.1-alpha2: 加载历史 + 启动队列 worker（失败自动重试）
        MailQueue.instance().loadHistory();
        if (SmtpConfig.queueRestore) MailQueue.instance().loadQueue();
        MailQueue.instance().ensureWorker();
        System.out.println("[SMTP API] SmtpApi v" + SmtpApi.API_VERSION + "." + SmtpApi.API_REVISION
                + " (" + SmtpApi.API_STAGE + ") ready, mode=" + SmtpConfig.mode
                + ", recipient=" + SmtpConfig.recipient
                + ", auth=" + SmtpConfig.smtpAuthMechanism
                + ", maxRetries=" + SmtpConfig.queueMaxRetries
                + ", pending=" + MailQueue.instance().pendingCount());
    }
}
