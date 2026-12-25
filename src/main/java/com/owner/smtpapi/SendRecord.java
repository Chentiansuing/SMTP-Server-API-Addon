package com.owner.smtpapi;

import java.util.UUID;

/**
 * 1.1-alpha2 —— 一条发送历史/队列记录。
 *
 * <p>纯数据类，字段用简单类型便于手写 JSON 序列化（零外部依赖）。
 * 密码/凭据绝不进入本记录。</p>
 *
 * @since 1.1-alpha2
 */
public final class SendRecord {
    public enum Status { PENDING, SENT, FAILED, RETRYING }

    public String id; // 1.1-alpha3: 非 final，便于从磁盘恢复原 ID
    public long createdAt; // loadHistory 反序列化时需要重设
    public final String to;
    public final String subject;
    public String status = Status.PENDING.name();
    public int attempts = 0;
    public long lastAttemptAt = 0;
    public String error = "";

    // 序列化用的完整消息内容（队列重发需要）
    // 不落盘到公开历史，仅内存队列持有
    transient MailMessage message;

    /** 1.1-alpha3: 终态回调（仅内存，不序列化），队列在发送完成时调用一次。 */
    transient SmtpApi.ResultCallback callback;

    /** 1.1-alpha3: 是否允许从失败历史重试（默认允许）。 */
    public boolean retryable = true;

    /** 1.1-beta1: 永久失败标记（535/550 等，不再自动重试）。 */
    public boolean permanentFailure = false;

    /** 1.1-beta1: 最近一次异常（仅内存，供队列做永久失败判定）。 */
    transient Exception lastException;

    public SendRecord(String to, String subject) {
        this.id = UUID.randomUUID().toString().substring(0, 8);
        this.createdAt = System.currentTimeMillis();
        this.to = to == null ? "" : to;
        this.subject = subject == null ? "" : subject;
    }

    public SendRecord(String to, String subject, MailMessage message) {
        this(to, subject);
        this.message = message;
    }

    public Status statusEnum() {
        try { return Status.valueOf(status); }
        catch (Exception e) { return Status.FAILED; }
    }

    public boolean isTerminal() {
        Status s = statusEnum();
        return s == Status.SENT || s == Status.FAILED;
    }
}
