package com.owner.smtpapi.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

/**
 * 1.1-alpha1 — SSAA 客户端入口：P 键打开配置界面。
 * KeyBindingHelper 来自 Fabric API（前置模组本不需 Fabric API，但键位绑定依赖它）。
 */
public final class SmtpClientMod implements ClientModInitializer {

    private static final KeyBinding CONFIG_KEY = KeyBindingHelper.registerKeyBinding(
            new KeyBinding("key.smtpserverapiaddon.config", InputUtil.Type.KEYSYM,
                    GLFW.GLFW_KEY_P, "category.smtpserverapiaddon.config"));

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (CONFIG_KEY.wasPressed() && mc.player != null) {
                mc.setScreen(new SmtpConfigScreen());
            }
        });
    }
}
