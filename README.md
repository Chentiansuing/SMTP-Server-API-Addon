# SMTP Server API Addon

> Minecraft 1.20.1 Fabric 前置库模组 —— 为其他模组提供异步邮件发送 API。

## 特性

- **双通道可切换**：`formsubmit`（免密中继，默认）/ 标准 SMTP（SSL 465 / STARTTLS 587）。
- **游戏内配置界面（P 键）**：可视化切换通道、填服务器/账号/授权码、自检、一键测试发送，无需手改 properties。
- **多邮箱服务商预设**：网易 163/yeah.net/126、QQ、Gmail、Outlook、腾讯企业邮，一键填入 host/port/ssl。
- **1.1-alpha2 新增：富邮件**：多收件人（To/Cc/Bcc）、HTML 正文、附件（MIME multipart）、优先级。
- **1.1-alpha2 新增：邮件模板**：内置反馈/崩溃报告/通用/空白模板，`{{变量}}` 占位符替换。
- **1.1-alpha2 新增：持久化发送队列**：失败按指数退避自动重试（可配次数），历史 JSON 落盘，配置 GUI 内可查看历史/队列。
- **1.1-alpha2 新增：速率限制**：队列两次发送最小间隔可配，避免触发服务商限流。
- **1.1-alpha3 新增：SMTP 协议健壮性**：校验每一步回复码（220/250/334/235/354/221）并解析多行回复，4xx/5xx 不再被当成成功；信封地址拒绝 CRLF 注入。
- **1.1-alpha3 新增：批量与回调**：`sendBulk` / `sendBatch` 批量入队（受队列限速），`enqueue(msg, callback)` 提供终态回调，`getStatus(id)` 查单封状态。
- **1.1-alpha3 新增：队列重启恢复**：磁盘队列含正文/重试次数/记录 ID，重启后自动继续发送；失败记录可一键重试并统计成功/失败/待发/重试中。
- **1.1-alpha3 新增：模板安全与批处理**：`{{变量}}` 自动 HTML 转义、`{{{变量}}}` 输出原文、`renderBatch` 批量个性化渲染；配置自检 `checkConfig()`。
- **1.1 Beta 1 新增：EHLO 能力解析与 AUTH 协商**（`auth.SmtpAuth`）：解析 EHLO 多行响应（AUTH / STARTTLS / SIZE / PIPELINING），TLS 握手后重新 EHLO，按服务器能力自动选择 **XOAUTH2 → PLAIN → LOGIN**，支持手动指定机制；不再无条件 `AUTH LOGIN`。
- **1.1 Beta 1 新增：严格 JSON 与原子落盘**（`json.MiniJson`）：完整保存 To/Cc/Bcc/HTML/优先级/附件（base64，带大小上限），正确处理转义引号与换行；临时文件 + `ATOMIC_MOVE` 防止断电损坏队列，重复恢复自动去重。
- **1.1 Beta 1 新增：FormSubmit 附件与响应校验**：附件编码进 `_attachments` 并在正文列出清单，超限明确报错（不再静默丢附件）；HTTP 200 但 `{"success":false}` 不再被误判为成功。
- **1.1 Beta 1 新增：失败分类与队列控制**：535/550/551/552/553 等永久 5xx 默认立即终止并回调，不浪费重试次数；新增 `cancel(id)`、`flush(timeoutMs)`；GUI 增加 AUTH 机制切换、重试/限速调节、自检、错误码与「取消待发」。
- **异步发送**：守护线程执行，永不阻塞游戏主线程。
- **零重依赖**：只用 JDK HttpClient + 手写 SMTP 协议（配置 GUI 需 Fabric API）。
- **安全**：凭据绝不打印、不写日志；密码框遮蔽显示，历史不含凭据。

## 接入方式

```java
// 经典接口（1.0 起，完全兼容）
SmtpApi.send("someone@example.com", "标题", "正文",
    (ok, msg) -> System.out.println(ok ? "sent" : "failed"));

// 1.1 富邮件：多收件人 / CC / 附件
MailMessage m = new MailMessage("a@x.com", "标题", "正文")
    .cc("b@x.com").attach("log.txt", logBytes);
SmtpApi.send(m);

// 1.1 模板
MailMessage t = MailTemplate.render(MailTemplate.BUG_REPORT,
    Map.of("mod", "SCT", "version", "1.3", "detail", "启动崩溃"));
SmtpApi.send(t);

// 1.1 队列（失败自动重试，可查历史）
SendRecord rec = SmtpApi.enqueue(m);
List<SendRecord> history = SmtpApi.getHistory();

// 1.1-alpha3 批量模板 + 终态回调 + 状态追踪
List<String> ids = SmtpApi.sendBatch(MailTemplate.NOTIFY,
    List.of(Map.of("title", "A"), Map.of("title", "B")),
    (ok, msg) -> System.out.println(ok ? "sent" : "failed"));
SendRecord one = SmtpApi.getStatus(ids.get(0));
int[] stats = SmtpApi.getStats();      // [sent, failed, pending, retrying]
String issue = SmtpApi.checkConfig();  // null = 配置可用

// 1.1 Beta 1 取消待发 / 等待队列清空
SmtpApi.cancel(ids.get(0));
SmtpApi.flush(30_000);
```

无回调简化版：`SmtpApi.send(to, subject, body)`。API 版本见 `SmtpApi.API_VERSION`（当前 `1.1`）、修订号 `SmtpApi.API_REVISION`（Beta 1 = `4`）、阶段 `SmtpApi.API_STAGE`（`Beta 1`）。**所有旧接口 100% 兼容。**

## 配置

按 **P** 键打开配置界面，或首次启动后编辑 `config/smtp-api.properties`：

| 键 | 默认 | 说明 |
|---|---|---|
| `mode` | `formsubmit` | `formsubmit` / `smtp` |
| `recipient` | `abcdefgabcdefg2026@yeah.net` | 默认收件人 |
| `smtp.host` / `smtp.port` / `smtp.ssl` | 网易 465 SSL | 由服务商预设一键填入 |
| `smtp.user` / `smtp.password` | 空 | 账号 / 授权码 |
| `smtp.from` | 空（同 user） | 发件人 |
| `smtp.auth.mechanism` | `auto` | `auto` / `plain` / `login` / `xoauth2`（Beta 1） |
| `smtp.oauth2.token` | 空 | XOAUTH2 Bearer token，选填（Beta 1） |
| `timeout.ms` | `10000` | 连接/读取超时 |
| `queue.max.retries` | `3` | 队列最大重试次数（指数退避） |
| `queue.cooldown.ms` | `1500` | 队列两次发送最小间隔 |
| `queue.max.history` | `50` | 历史最多保留条数 |
| `queue.restore` | `true` | 启动时恢复磁盘上未发送的队列（alpha3） |
| `queue.retry.permanent.5xx` | `false` | 是否对 535/550 等永久 5xx 也重试（Beta 1，默认不重试） |
| `formsubmit.max.attachment.bytes` | `262144` | FormSubmit 附件总字节上限（Beta 1） |
| `queue.max.attachment.bytes` | `524288` | 持久化队列附件总字节上限（Beta 1） |

FormSubmit 模式需收件人先在 formsubmit.co 验证一次。历史保存在 `config/smtp-history.json`，队列保存在 `config/smtp-queue.json`（严格 JSON + 原子写，含完整消息与附件，可跨重启续发）。

## 自测

```bash
bash tools/selftest_b1.sh   # 58 项纯 Java 自测，无需 Minecraft/Fabric
```

## 兼容

Minecraft 1.20.1 / Fabric Loader 0.15.11+ / Fabric API / Java 17。

## 使用方

- [StarCore Tech](https://github.com/Chentiansuing/StarCore-Tech) 1.2.1 起，配置菜单的"联系作者"通过本模组真发邮件。

## 许可

Apache-2.0
