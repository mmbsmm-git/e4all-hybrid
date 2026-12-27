# e4all hybrid — 自主选择中继 / 原本 P2P

基于 `Synquox/e4all` 3.0.0-beta（`rererewrite` 分支，commit `593fe4f`）的改造版。
目的：把 3.0.0 砍掉的经典 QUIC 中继加回来，同时**保留原本那套 direct-only P2P**，由房主自己选。

## 三种模式

| 模式 | 走什么 | 适合 |
|---|---|---|
| `RELAY`（默认） | 2.3.0 的 e4mc QUIC relay + broker，拿到 `xxx.e4mc.link` 域名 | 原版客户端直接进、对称 NAT/CGNAT、手机做客机 |
| `P2P` | 原本 3.0.0：Long Connection Code `v1_...` + STUN / UPnP / NAT-PMP / PCP / UDP 打洞 | 双方都装 e4all、想要直连低延迟 |
| `AUTO` | 先起 P2P；`autoRelayFallbackMs`（默认 20s）内没拿到直连 ticket，或直连直接失败，就自动切中继 | 不想判断网络、要兜底 |

切换方式任选其一：
- 游戏内 `/e4all mode relay|p2p|auto`（立即重启当前世界的 session）；`/e4all mode` 查看当前
- 配置文件 `config/e4all/e4all.toml` 的 `hostMode = "RELAY"`

## 实现要点

- 模式分派放在 `QuiclimeSession.startAsync()`：RELAY 时不再启动 direct 栈，改为委托给新增的 `RelaySession`，并通过 `StateListener` 把 `state` / `assignedDomain` 同步回来。这样 `SessionManager`、命令、设置界面、Doctor 报告的既有类型契约全部不用改。
- `RelaySession` 由 `v2.3.0` tag 的 `QuiclimeSession` 改名而来，保留 QUIC 控制流（broker → domain assignment → 游戏流量走 `QuicStreamChannel` → keepalive），删除了 3.0.0 已不需要的 Dialtone sidecar 与 relay-map 逻辑；状态枚举复用 `QuiclimeSession.State`。
- `Config` 加回 `useBroker` / `brokerUrl` / `relayHost` / `relayPort` / `keepaliveIntervalSeconds` / `relayConnectTimeoutMs`，新增 `hostMode`、`autoRelayFallbackMs`。
- `AndroidNatives` 合并了两套准备逻辑：`BundledNatives`（iroh，供 P2P）与 `libnetty_quiche.so` + `libc++_shared.so` / `libcxxpreload.so`（供 RELAY 的 QUIC）。**类名保持 `AndroidNatives` 不变**，否则 `libcxxpreload.so` 里的 JNI 符号 `Java_link_e4all_AndroidNatives_preloadCxx0` 会对不上。四个 Bionic so 从 v2.3.0 复制进 `common/src/main/resources/assets/e4all/natives/android-aarch64/`。
- `ServerConnectionListenerMixin`：只在 `P2P` 且 iroh native 不可用时拦截；RELAY / AUTO 放行，RELAY 在 Android 缺 quiche native 时只警告不阻断。
- `/e4all invite`（短邀请码）在 RELAY 下返回 `NOT_CONFIGURED`；`/e4all stop`、`restart`、`doctor`、`status` 两种模式通用。
- `AUTO` 回退会先 `stopSync()` 收掉 direct 栈，再把同一份 `handler` / `group` 交给 relay，避免两套栈抢端口。

## 构建

JDK 21、Gradle 9.6.1（仓库自带 wrapper）、Architectury Loom 1.17-SNAPSHOT。

```bash
./gradlew :fabric:build
# 产物：fabric/build/libs/e4all-fabric-3.0.0-hybrid.1.jar
```

`gradle/natives.gradle` 的 `stageNatives` 会在构建期按 `gradle/natives.lock` 下载并 SHA-256 校验 7 个平台的 iroh native（P2P 用），与仓库内手动放进来的 4 个 Bionic QUIC native（RELAY 用）互不冲突：前者落在 `assets/e4all/natives/<platform>/`，后者在 `assets/e4all/natives/android-aarch64/`。

## 已知限制

- **依赖上游中继服务**：`broker.e4mc.link` 与 `test.e4mc.link` 是 e4mc 官方基础设施，不在本仓库控制范围内；若服务关停，RELAY 模式同样失效。可用 `useBroker=false` + 自填 `relayHost`/`relayPort` 指向自建中继。
- Android 上 RELAY 需要 Bionic 版 `libnetty_quiche.so`（已打包）且 `java.io.tmpdir` 可写可执行；部分启动器的 app 私有目录有 noexec 限制会导致加载失败，日志里会有 `Failed to load the QUIC native library on Android`。此时用 P2P 模式。
- 未做双端实机联机验证；只保证编译、mixin 配置、access widener、remapJar 通过。
- 和真 e4mc 同时安装时，`ServerConnectionListenerMixin` 的 `link.e4mc.Agnos` 检测仍会让本 mod 退化为"仅离线模式插件"，不会另起一条隧道（避免抢同一端口）。

## 许可

沿用上游 `LICENSE`（LGPL-3.0-or-later，见 `fabric.mod.json`）；README 中标注 MIT 属上游历史描述，再分发请以上游 LICENSE 为准。
