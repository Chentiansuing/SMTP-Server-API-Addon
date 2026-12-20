package com.owner.smtpapi.client;

import com.owner.smtpapi.MailQueue;
import com.owner.smtpapi.SendRecord;
import com.owner.smtpapi.SmtpApi;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 1.1-alpha2 —— 发送历史 / 队列查看界面。
 * 展示最近发送记录（状态/收件人/时间/重试次数），可清空历史。
 */
public final class SmtpHistoryScreen extends Screen {

    private static final int W = 460, H = 300;
    private static final SimpleDateFormat FMT = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA);

    private final Screen parent;
    private int px, py, scroll = 0;
    private ButtonWidget upBtn, downBtn;

    public SmtpHistoryScreen(Screen parent) {
        super(Text.literal("§6SMTP 发送历史 / 队列"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        px = (width - W) / 2;
        py = (height - H) / 2;

        upBtn = addDrawableChild(ButtonWidget.builder(Text.literal("▲ 上翻"), b -> {
            scroll = Math.max(0, scroll - 5);
        }).dimensions(px + 20, py + H - 30, 80, 20).build());
        downBtn = addDrawableChild(ButtonWidget.builder(Text.literal("▼ 下翻"), b -> {
            scroll += 5;
        }).dimensions(px + 110, py + H - 30, 80, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("§c清空历史"), b -> {
            SmtpApi.clearHistory(); scroll = 0;
        }).dimensions(px + 200, py + H - 30, 100, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("§7返回"), b ->
                MinecraftClient.getInstance().setScreen(parent))
                .dimensions(px + 310, py + H - 30, 80, 20).build());
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        renderBackground(ctx);
        ctx.fill(px, py, px + W, py + H, 0xFF0F1420);
        ctx.fill(px + 1, py + 1, px + W - 1, py + H - 1, 0xFF1A2233);
        ctx.drawBorder(px, py, W, H, 0xFF8A6A2A);

        MailQueue q = SmtpApi.queue();
        List<SendRecord> history = q.getHistory();
        List<SendRecord> pending = q.getPending();

        ctx.drawCenteredTextWithShadow(textRenderer, title, width / 2, py + 8, 0xFFFFFF);
        ctx.drawTextWithShadow(textRenderer,
                Text.literal("§e历史 " + history.size() + " 条  §7待发送 " + pending.size() + " 条"),
                px + 16, py + 24, 0xFFFFFF);

        int rowY = py + 40;
        int rowH = 16;
        int maxRows = (H - 80) / rowH;
        scroll = Math.min(scroll, Math.max(0, history.size() - maxRows));

        for (int i = 0; i < maxRows && scroll + i < history.size(); i++) {
            SendRecord r = history.get(scroll + i);
            String color = statusColor(r);
            String time = FMT.format(new Date(r.createdAt));
            String line = "[" + r.id + "] " + time + "  " + r.status + "  x" + r.attempts
                    + "  " + trunc(r.to, 16) + "  " + trunc(r.subject, 14);
            ctx.drawTextWithShadow(textRenderer, color + line, px + 16, rowY + i * rowH, 0xFFFFFF);
        }

        if (history.isEmpty()) {
            ctx.drawCenteredTextWithShadow(textRenderer,
                    Text.literal("§7暂无发送记录，去配置页测试发送或入队吧"), width / 2, py + 90, 0xAAAAAA);
        }

        // 待发送队列摘要
        int qY = py + H - 58;
        ctx.drawTextWithShadow(textRenderer,
                Text.literal("§b队列: " + (pending.isEmpty() ? "空"
                        : pending.get(0).to + " · " + pending.get(0).subject + (pending.size() > 1 ? " …" : ""))),
                px + 16, qY, 0xFFFFFF);

        super.render(ctx, mouseX, mouseY, delta);
    }

    private static String statusColor(SendRecord r) {
        switch (r.statusEnum()) {
            case SENT: return "§a";
            case FAILED: return "§c";
            case RETRYING: return "§e";
            default: return "§7";
        }
    }

    private static String trunc(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    @Override
    public boolean shouldPause() { return false; }
}
