package com.owner.smtpapi.client;

import com.owner.smtpapi.SmtpApi;
import com.owner.smtpapi.SmtpConfig;
import com.owner.smtpapi.SmtpPresets;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

/**
 * 1.1-alpha1 — SSAA 配置界面（P 键打开）。
 * 可视化切换通道、选服务商预设、填凭据、保存、测试发送。
 */
public final class SmtpConfigScreen extends Screen {

    private static final int W = 420, H = 320;
    private int px, py;

    private TextFieldWidget recipient, host, port, user, password, from;
    private int presetIndex = 0;
    private ButtonWidget presetBtn, modeBtn;
    private Text status = Text.literal("");

    public SmtpConfigScreen() { super(Text.literal("§bSMTP Server API Addon 配置")); }

    @Override
    protected void init() {
        px = (width - W) / 2;
        py = (height - H) / 2;
        int fx = px + 130, fw = 270;

        recipient = field(fx, py + 48, fw, SmtpConfig.recipient);
        host     = field(fx, py + 72, fw, SmtpConfig.smtpHost);
        port     = field(fx, py + 96, fw, String.valueOf(SmtpConfig.smtpPort));
        user     = field(fx, py + 120, fw, SmtpConfig.smtpUser);
        password = field(fx, py + 144, fw, SmtpConfig.smtpPassword);
        from     = field(fx, py + 168, fw, SmtpConfig.smtpFrom);

        // 密码遮蔽显示
        password.setRenderTextProvider((s, idx) -> Text.literal("*").asOrderedText());

        presetBtn = addDrawableChild(ButtonWidget.builder(Text.literal(""), b -> cyclePreset())
                .dimensions(fx, py + 24, fw, 20).build());
        modeBtn = addDrawableChild(ButtonWidget.builder(Text.literal(""), b -> {
            SmtpConfig.mode = "smtp".equals(SmtpConfig.mode) ? "formsubmit" : "smtp";
            updateModeLabel();
        }).dimensions(px + 20, py + 24, 100, 20).build());
        updateModeLabel();
        updatePresetLabel();

        addDrawableChild(ButtonWidget.builder(Text.literal("§a保存"), b -> save())
                .dimensions(px + 20, py + 202, 90, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("§b测试发送"), b -> testSend())
                .dimensions(px + 120, py + 202, 90, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("§c返回"), b ->
                MinecraftClient.getInstance().setScreen(null))
                .dimensions(px + 220, py + 202, 90, 20).build());
        // 1.1-alpha2: 历史/队列查看 + 队列发送
        addDrawableChild(ButtonWidget.builder(Text.literal("§6发送历史 / 队列"), b ->
                MinecraftClient.getInstance().setScreen(new SmtpHistoryScreen(this)))
                .dimensions(px + 20, py + 228, 180, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("§9入队测试(重试)"), b -> queueTest())
                .dimensions(px + 210, py + 228, 100, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("§d批量测试(3封)"), b -> batchTest())
                .dimensions(px + 320, py + 228, 100, 20).build());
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

    private void save() {
        SmtpConfig.recipient = recipient.getText().trim();
        SmtpConfig.smtpHost = host.getText().trim();
        SmtpConfig.smtpPort = parseInt(port.getText(), 465);
        SmtpConfig.smtpUser = user.getText().trim();
        SmtpConfig.smtpPassword = password.getText().trim();
        SmtpConfig.smtpFrom = from.getText().trim();
        if (SmtpConfig.smtpFrom.isEmpty()) SmtpConfig.smtpFrom = SmtpConfig.smtpUser;
        SmtpConfig.save();
        status = Text.literal("§a配置已保存到 config/smtp-api.properties");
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

    /** 1.1-alpha2: 入队测试（失败自动重试，可在历史页查看）。 */
    private void queueTest() {
        save();
        String body = "这是一封来自 SMTP Server API Addon 的队列测试邮件。";
        com.owner.smtpapi.SendRecord rec = SmtpApi.enqueue(SmtpConfig.recipient, "SSAA 队列测试", body);
        status = Text.literal("§a已入队 #" + rec.id + "（失败自动重试 " + SmtpConfig.queueMaxRetries + " 次）");
    }

    /** 1.1-alpha3: 模板批量发送测试（3 封个性化邮件，走队列限速）。 */
    private void batchTest() {
        save();
        String issue = SmtpApi.checkConfig();
        if (issue != null) {
            status = Text.literal("§c配置自检失败: " + issue);
            return;
        }
        java.util.List<java.util.Map<String, String>> vars = new java.util.ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            vars.add(java.util.Map.of("title", "SSAA 批量测试 #" + i, "message", "第 " + i + " 封个性化邮件"));
        }
        java.util.List<String> ids = SmtpApi.sendBatch(com.owner.smtpapi.MailTemplate.NOTIFY, vars, null);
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

        super.render(ctx, mouseX, mouseY, delta);
        ctx.drawCenteredTextWithShadow(textRenderer, status, width / 2, py + 256, 0xFFFFFF);
        ctx.drawCenteredTextWithShadow(textRenderer,
                Text.literal("§8P 键打开 · 密码不写入日志 · API v" + SmtpApi.API_VERSION + "." + SmtpApi.API_REVISION), width / 2, py + 290, 0x888888);
    }

    private void label(DrawContext ctx, String s, int y) {
        ctx.drawTextWithShadow(textRenderer, "§e" + s, px + 16, y, 0xFFFFFF);
    }

    @Override
    public boolean shouldPause() { return false; }
}
