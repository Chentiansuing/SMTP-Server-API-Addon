package com.owner.smtpapi;

import net.fabricmc.api.ModInitializer;

/** 前置库入口：加载配置，暴露 SmtpApi 供其他模组调用。 */
public final class SmtpApiMod implements ModInitializer {
    @Override
    public void onInitialize() {
        SmtpConfig.load();
        System.out.println("[SMTP API] SmtpApi v" + SmtpApi.API_VERSION
                + " ready, mode=" + SmtpConfig.mode + ", recipient=" + SmtpConfig.recipient);
    }
}
