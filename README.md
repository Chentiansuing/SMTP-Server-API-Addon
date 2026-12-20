# SMTP Server API Addon

> Minecraft 1.20.1 Fabric 前置库模组 —— 为其他模组提供异步邮件发送 API。

## 特性

- **双通道可切换**：`formsubmit`（免密中继，默认）/ 标准 SMTP（SSL 465 / STARTTLS 587）。
- **1.1-alpha1 新增：游戏内配置界面（P 键）**：可视化切换通道、填服务器/账号/授权码、一键测试发送，无需手改 properties。
- **1.1-alpha1 新增：多邮箱服务商预设**：网易 163/yeah.net/126、QQ、Gmail、Outlook、腾讯企业邮，一键填入 host/port/ssl。
- **异步发送**：守护线程执行，永不阻塞游戏主线程。
- **零重依赖**：只用 JDK HttpClient + 手写 SMTP 协议（配置 GUI 需 Fabric API）。
- **安全**：凭据绝不打印、不写日志；密码框遮蔽显示。

## 接入方式

```java
SmtpApi.send("someone@example.com", "标题", "正文",
    (ok, msg) -> System.out.println(ok ? "sent" : "failed"));
```

无回调简化版：`SmtpApi.send(to, subject, body)`。

## 配置

按 **P** 键打开配置界面，或首次启动后编辑 `config/smtp-api.properties`：

| 键 | 默认 | 说明 |
|---|---|---|
| `mode` | `formsubmit` | `formsubmit` / `smtp` |
| `recipient` | `abcdefgabcdefg2026@yeah.net` | 默认收件人 |
| `smtp.host` / `smtp.port` / `smtp.ssl` | 网易 465 SSL | 由服务商预设一键填入 |
| `smtp.user` / `smtp.password` | 空 | 账号 / 授权码 |
| `smtp.from` | 空（同 user） | 发件人 |

FormSubmit 模式需收件人先在 formsubmit.co 验证一次。

## 兼容

Minecraft 1.20.1 / Fabric Loader 0.15.11+ / Fabric API / Java 17。

## 使用方

- [StarCore Tech](https://github.com/Chentiansuing/StarCore-Tech) 1.2.1 起，配置菜单的"联系作者"通过本模组真发邮件。

## 许可

Apache-2.0
