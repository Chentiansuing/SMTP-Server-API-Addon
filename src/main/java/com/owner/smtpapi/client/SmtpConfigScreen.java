package com.owner.smtpapi.client;

import com.owner.smtpapi.MailTemplate;
import com.owner.smtpapi.SendRecord;
import com.owner.smtpapi.SmtpApi;
import com.owner.smtpapi.SmtpConfig;
import com.owner.smtpapi.SmtpPresets;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 1.1-beta1 — SSAA 配置界面（P 键打开）。
 * 可视化切换通道、选服务商预设、协商 AUTH 机制、调队列限速、自检并测试发送。
 */
public final class SmtpConfigScreen extends Screen {

    private static final int W = 440, H = 360;
    private static final String[] MECHANISMS = { "auto", "plain", "login", "xoauth2" };
    private int px, py;

    private TextFieldWidget recipient, host, port, user, password, from, retries, cooldown;
    private int presetIndex = 0;
    private int mechIndex = 0;
    private ButtonWidget presetBtn, modeBtn, authBtn;
    private Text status = Text.literal("");

    public SmtpConfigScreen() { super(Text.literal("§bSMTP Server API Addon 配置")); }

    @Override
    protected void init() {
        px = (width - W) / 2;
        py = (height - H) / 2;
        int fx = px + 135, fw = 285;

        recipient = field(fx, py + 48, fw, SmtpConfig.recipient);
        host     = field(fx, py + 72, fw, SmtpConfig.smtpHost);
        port     = field(fx, py + 96, fw, String.valueOf(SmtpConfig.smtpPort));
        user     = field(fx, py + 120, fw, SmtpConfig.smtpUser);
        password = field(fx, py + 144, fw, SmtpConfig.smtpPassword);
        from     = field(fx, py + 168, fw, SmtpConfig.smtpFrom);
        retries  = field(px + 105, py + 216, 85, String.valueOf(SmtpConfig.queueMaxRetries));
        cooldown = field(px + 290, py + 216, 85, String.valueOf(SmtpConfig.queueCooldownMs));

        password.setRenderTextProvider((s, idx) -> Text.literal("*").asOrderedText());
        for (int i = 0; i < MECHANISMS.length; i++) {
            if (MECHANISMS[i].equals(SmtpConfig.smtpAuthMechanism)) mechIndex = i;
        }

        presetBtn = addDrawableChild(ButtonWidget.builder(Text.literal(""), b -> cyclePreset())
                .dimensions(fx, py + 24, fw, 20).build());
        modeBtn = addDrawableChild(ButtonWidget.builder(Text.literal(""), b -> {
            SmtpConfig.mode = "smtp".equals(SmtpConfig.mode) ? "formsubmit" : "smtp";
            updateModeLabel();
        }).dimensions(px + 16, py + 24, 105, 20).build());
        authBtn = addDrawableChild(ButtonWidget.builder(Text.literal(""), b -> {
            mechIndex = (mechIndex + 1) % MECHANISMS.length;
            SmtpConfig.smtpAuthMechanism = MECHANISMS[mechIndex];
            updateAuthLabel();
        }).dimensions(px + 16, py + 192, 160, 20).build());
        updateModeLabel();
        updatePresetLabel();
        updateAuthLabel();

        addDrawableChild(ButtonWidget.builder(Text.literal("§a保存"), b -> save())
                .dimensions(px + 16, py + 244, 85, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("§b测试发送"), b -> testSend())
                .dimensions(px + 110, py + 244, 95, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("§e自检"), b -> selfCheck())
                .dimensions(px + 214, py + 244, 70, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("§c返回"), b ->
                MinecraftClient.getInstance().setScreen(null))
                .dimensions(px + 293, py + 244, 80, 20).build());

        addDrawableChild(ButtonWidget.builder(Text.literal("§6发送历史 / 队列"), b ->
                MinecraftClient.getInstance().setScreen(new SmtpHistoryScreen(this)))
                .dimensions(px + 16, py + 270, 180, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("§9入队测试(重试)"), b -> queueTest())
                .dimensions(px + 202, py + 270, 110, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("§d批量测试(3封)"), b -> batchTest())
                .dimensions(px + 318, py + 270, 106, 20).build());
    }

    private TextFieldWidget field(int x, int y, int w, String value) {
        TextFieldWidget f = new TextFieldWidget(textRenderer, x, y, w, 18, Text.literal(""));
        f.setMaxLength(256);
        f.setText(value);
        addDrawableChild(f);
        return f;
    }

    private void cyclePreset() {
        presetIndex = (presetIndex + 1) % SmtpPresets.ALL.length;
        SmtpPresets.Preset p = SmtpPresets.ALL[presetIndex];
        SmtpPresets.apply(p);
        host.setText(p.host);
        port.setText(String.valueOf(p.port));
        status = Text.literal("§7" + p.note);
        updatePresetLabel();
    }

    private void updatePresetLabel() {
        SmtpPresets.Preset p = SmtpPresets.ALL[presetIndex];
        presetBtn.setMessage(Text.literal("§e服务商预设: " + p.name + "  ▸ (点击切换)"));
    }

    private void updateModeLabel() {
        boolean smtp = "smtp".equals(SmtpConfig.mode);
        modeBtn.setMessage(Text.literal(smtp ? "§a通道: SMTP" : "§b通道: FormSubmit"));
    }

    private void updateAuthLabel() {
        authBtn.setMessage(Text.literal("§cAUTH 协商: " + MECHANISMS[mechIndex] + " ▸"));
    }

    private void save() {
        SmtpConfig.recipient = recipient.getText().trim();
        SmtpConfig.smtpHost = host.getText().trim();
        SmtpConfig.smtpPort = parseInt(port.getText(), 465);
        SmtpConfig.smtpUser = user.getText().trim();
        SmtpConfig.smtpPassword = password.getText().trim();
        SmtpConfig.smtpFrom = from.getText().trim();
        if (SmtpConfig.smtpFrom.isEmpty()) SmtpConfig.smtpFrom = SmtpConfig.smtpUser;
        SmtpConfig.queueMaxRetries = Math.max(1, parseInt(retries.getText(), 3));
        SmtpConfig.queueCooldownMs = Math.max(0, parseInt(cooldown.getText(), 1500));
        SmtpConfig.smtpAuthMechanism = MECHANISMS[mechIndex];
        SmtpConfig.save();
        status = Text.literal("§a配置已保存到 config/smtp-api.properties");
    }

    private void selfCheck() {
        save();
        String issue = SmtpApi.checkConfig();
        status = Text.literal(issue == null
                ? "§a配置自检通过 · API v" + SmtpApi.API_VERSION + "." + SmtpApi.API_REVISION
                : "§c配置自检失败: " + issue);
    }

    private void testSend() {
        save();
        String issue = SmtpApi.checkConfig();
        if (issue != null) {
            status = Text.literal("§c配置自检失败: " + issue);
            return;
        }
        String body = "这是一封来自 SMTP Server API Addon 的测试邮件。";
        SmtpApi.send(SmtpConfig.recipient, "SSAA 测试邮件", body,
                (ok, msg) -> MinecraftClient.getInstance().execute(() ->
                        status = Text.literal(ok ? "§a测试邮件已提交发送" : "§c发送失败: " + msg)));
        status = Text.literal("§7正在发送测试邮件…");
    }

    private void queueTest() {
        save();
        String body = "这是一封来自 SMTP Server API Addon 的队列测试邮件。";
        SendRecord rec = SmtpApi.enqueue(SmtpConfig.recipient, "SSAA 队列测试", body);
        status = Text.literal("§a已入队 #" + rec.id + "（失败自动重试 " + SmtpConfig.queueMaxRetries + " 次）");
    }

    private void batchTest() {
        save();
        String issue = SmtpApi.checkConfig();
        if (issue != null) {
            status = Text.literal("§c配置自检失败: " + issue);
            return;
        }
        List<Map<String, String>> vars = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            vars.add(Map.of("title", "SSAA 批量测试 #" + i, "message", "第 " + i + " 封个性化邮件"));
        }
        List<String> ids = SmtpApi.sendBatch(MailTemplate.NOTIFY, vars, null);
        status = Text.literal("§a已批量入队 " + ids.size() + " 封，可在历史页查看");
    }

    private static int parseInt(String v, int def) {
        try { return Integer.parseInt(v.trim()); } catch (Exception e) { return def; }
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        renderBackground(ctx);
        ctx.fill(px, py, px + W, py + H, 0xFF0F1420);
        ctx.fill(px + 1, py + 1, px + W - 1, py + H - 1, 0xFF1A2233);
        ctx.drawBorder(px, py, W, H, 0xFF3A5A88);

        ctx.drawCenteredTextWithShadow(textRenderer, title, width / 2, py + 8, 0xFFFFFF);
        label(ctx, "收件人", py + 52);
        label(ctx, "SMTP 主机", py + 76);
        label(ctx, "端口", py + 100);
        label(ctx, "账号", py + 124);
        label(ctx, "授权码/密码", py + 148);
        label(ctx, "发件人(可空)", py + 172);
        label(ctx, "重试", py + 220);
        ctx.drawTextWithShadow(textRenderer, "§e限速 ms", px + 202, py + 220, 0xFFFFFF);

        super.render(ctx, mouseX, mouseY, delta);
        ctx.drawCenteredTextWithShadow(textRenderer, status, width / 2, py + 302, 0xFFFFFF);
        ctx.drawCenteredTextWithShadow(textRenderer,
                Text.literal("§8P 键打开 · 密码不写入日志 · API v" + SmtpApi.API_VERSION + "." + SmtpApi.API_REVISION
                        + " (" + SmtpApi.API_STAGE + ")"), width / 2, py + 332, 0x888888);
    }

    private void label(DrawContext ctx, String s, int y) {
        ctx.drawTextWithShadow(textRenderer, "§e" + s, px + 16, y, 0xFFFFFF);
    }

    @Override
    public boolean shouldPause() { return false; }
}
