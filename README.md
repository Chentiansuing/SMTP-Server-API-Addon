# SMTP Server API Addon

> Minecraft 1.20.1 Fabric 前置库模组 —— 为其他模组提供异步邮件发送 API。

## 特性

- **双通道可切换**（`config/smtp-api.properties` 的 `mode`）：
  - `formsubmit`（默认）：免密邮件中继，无需发件账号。收件人需先在 [formsubmit.co](https://formsubmit.co) 验证一次。
  - `smtp`：标准 SMTP 协议（SSL 465 / STARTTLS 587），填服务器/端口/账号/授权码即可。
- **异步发送**：守护线程执行，永不阻塞游戏主线程。
- **零重依赖**：不打包 JavaMail，只用 JDK 内置 HttpClient + 手写 SMTP 协议。
- **安全**：凭据绝不打印、不写日志。
- **可选前置**：调用方用反射接入时，即使不装本模组也能降级运行。

## 接入方式

```java
SmtpApi.send("someone@example.com", "标题", "正文",
    (ok, msg) -> System.out.println(ok ? "sent" : "failed"));
```

无回调简化版：`SmtpApi.send(to, subject, body)`。

## 配置

首次启动生成 `config/smtp-api.properties`：

| 键 | 默认 | 说明 |
|---|---|---|
| `mode` | `formsubmit` | 发件通道：`formsubmit` / `smtp` |
| `recipient` | `abcdefgabcdefg2026@yeah.net` | 默认收件人 |
| `formsubmit.endpoint` | `https://formsubmit.co/ajax/` | FormSubmit AJAX 端点前缀 |
| `smtp.host` | `smtp.yeah.net` | SMTP 服务器 |
| `smtp.port` | `465` | SMTP 端口 |
| `smtp.user` / `smtp.password` | 空 | SMTP 账号 / 授权码 |
| `smtp.from` | 空（同 user） | 发件人地址 |
| `smtp.ssl` | `true` | 465 用 true；587 用 false（STARTTLS） |
| `timeout.ms` | `10000` | 连接/读取超时 |

## 兼容

Minecraft 1.20.1 / Fabric Loader 0.15.11+ / Java 17。作为前置库，无 Fabric API 依赖。

## 使用方

- [StarCore Tech](https://github.com/Chentiansuing/StarCore-Tech) —— 1.2.1-prerelease2 起，配置菜单的"联系作者"通过本模组真发邮件。

## 许可

Apache-2.0
