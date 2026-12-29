# 外部依赖与集成边界

## 按目标选择

| 目标 | 必需依赖 | 是否需要非公开源码 |
| --- | --- | --- |
| Rust SRF 演示 | Rust、Cargo、flate2（zlib-rs 后端）、hex，测试另用 serde_json | 否 |
| 阅读协议、分析样例 | 浏览器、JSON 阅读器 | 否 |
| 运行 Python 编解码和离线测试 | Linux、Python ≥ 3.10，含 zlib、fcntl 等标准库 | 否 |
| 模组发送和接收二进制短信 | 上述环境、ADB、已授权 AT 通道、实验 SIM 和支持 SMS over NAS 的网络 | 基础 PDU 路径无需 Agent SDK |
| 完整 Python 身份、发现和组网 | 兼容的 Agent Connect SDK 0.17.11 源码及其运行依赖 | 需另行提供 SDK |
| 构建 Android 客户端 | Bash、Python 3、JDK 21、Android SDK Platform 35 和 Build Tools 35.0.0 | 否，需自行提供实验参数和签名 |
| 构建 Go 桥接服务 | Go 1.26.0、gRPC、Protobuf、free6gc-lib 和两个本地 Go 模块 | 需要定制 free6GC |
| 联调双向业务 | 5G SA 实验网、SRF、NAS 编解码服务、IDM、ACF、CSF 及其配套网元 | 需要兼容的核心网部署 |

## Rust 演示

[core/srf-demo](core/srf-demo) 的运行依赖和测试依赖列在 [Cargo.toml](core/srf-demo/Cargo.toml)，具体版本由 [Cargo.lock](core/srf-demo/Cargo.lock) 锁定。编译时读取仓库中的 `core/bridge/sms_v3.dict`。无需安装 Go、外部 Agent SDK 或私有核心网。仅在运行跨语言测试时需要 Python。

## Python

独立编解码使用 [sms_nas.py](sdk/python/src/agent_sdk/sms_nas.py)。运行离线示例时不要让另一个已安装的同名 `agent_sdk` 包遮蔽本仓库的命名空间包。

完整业务示例使用外部 `agent-connect-sdk==0.17.11`。该 SDK 的依赖包括 `aiohttp>=3.9,<4`、`aioquic>=1.3,<2`、`aiortc>=1.14,<2`、`cryptography>=42,<47`、`httpx>=0.25,<1`、`pyroute2>=0.7,<1`。其中组网验签直接依赖 cryptography 和 SDK 的 security 模块。QUIC 和 WebRTC 是外部 SDK 的依赖。

### SDK 集成点

使用外部 SDK 的独立工作副本。将 [三个扩展文件](sdk/python/src/agent_sdk) 放入该副本的 `src/agent_sdk/`。若 SDK 尚未集成控制通道，按以下接口适配。单独安装 PyPI 包无法自动合并这些文件。

1. 在 `sdk.py` 导入 `from .sms_control import SmsControlMixin`，让 `AgentSdk` 继承该 mixin。已包含同名方法的分支应逐项核对，类内方法优先于 mixin。
2. 在保存状态时使用 `*self._state_endpoint()` 取得主机、端口和通道。清理状态时使用 `*self._state_endpoint()[:2]`。控制通道模式下没有数据面配置。
3. 发布能力时，若 `self._config is None`，使用 `self._service_endpoint`，空值应拒绝发布。完整数据面模式沿用原来的地址。
4. 创建组成功后，若 `self._groups is None` 且存在 `_control_endpoint`，使用下列分支代替访问数据面组管理器。

```python
from .sms_group import snapshot as sms_snapshot

applied = self._control_endpoint[2] == "sms" and sms_snapshot().get("group_id") == group_id
info = GroupInfo(group_id, group_name, "ACTIVE" if applied else "PENDING")
self._group_info[group_id] = info
return info
```

[demo.py](sdk/python/examples/demo.py) 可通过 `ACN_CHANNEL=sms` 或 `http` 选择控制通道。HTTP 路径还需要 `ACN_RUNTIME_HOST` 和 `ACN_RUNTIME_PORT`。原始内层报文接口 `exchange_acn_nas()` 仅适用于 SMS 通道。发布技能示例需要本地签发的 `state/patrol.vc`。运行组网监听器会自动处理邀请与下行配置。

## Android

[build.sh](android/build.sh) 使用 aapt、javac、d8、zipalign 直接构建，Java 源码级别为 11。使用系统 SmsManager、TelephonyManager、AndroidKeyStore 和 java.util.zip。未依赖 Gradle、第三方短信库或 Python SDK。

设置下表中的 `SMS_NCI` 和 `ACN_CORE_SPKI` 后运行 `./android/build.sh`。默认 SDK 位置为 `$HOME/android-sdk`，可用 `ANDROID_HOME` 覆盖。输出 `android/build/sms-over-nas-unsigned.apk`，安装前需自行签名。清单的 minSdk 为 29，当前发送逻辑调用 API 31 的 createForSubscriptionId，实际收发请使用 Android 12 或更新版本。应用要求实验卡放在 SIM 2、设为默认短信卡并授予所需短信、电话和定位权限。

## Go 桥接服务

[go.mod](core/bridge/go.mod) 和 [go.sum](core/bridge/go.sum) 列出版本及校验值。桥接服务直接使用 gRPC 1.79.3、Protobuf 1.36.11 和 [free6gc-lib/nas/acn](https://github.com/acore2026/free6gc-lib/tree/67c59b2e7453/nas/acn)。其余两个模块由定制 free6GC 工程提供。放在仓库根目录下的下列位置，或为目录创建本地符号链接。

```text
external/free6gc/
├── free6gc-api-go/       # free6gc/v1，NAS、SRF 和事件服务的 gRPC 定义
└── ec/acn/acf/           # AgentCoordinationService 及其 API
```

保留外部工程的目录结构及其内部依赖。仅有标准版 free5GC 无法提供这些接口。私有工程地址、访问凭据和源码不随本仓库分发。

```bash
(cd core/bridge && go test ./... && go build -o bridge .)
# 可选，构建支持组网解散的 ACF，保留其源文件
./core/acf-overlay/build.sh
```

- `bridge inspect` 调用 NAS 编解码和 SRF 路由校验接口。它会访问实际网元，不应用作离线测试。
- `bridge serve` 启动接收服务，校验并应用 SRF 路由。SRF 将外层为 SMS 的上行 NAS 转到 Bridge。桥接服务向 IDM 或 ACF 分发内层消息，通过 SRF 下发响应，并将相关过程事件转送 CSF。
- 解散组网用到 ACF 侧的额外 RPC。overlay 依赖 ACF 内部的 service 实现及 VN Control API。构建结果位于 `core/acf-overlay/build/acf`。启动该 ACF 时须设置 `SMS_BRIDGE_IP` 限定调用来源。
- 需要配套部署支持 SMS 注册能力、路由回传、空闲态唤醒与业务回调的核心网。仓库未包含这些外部网元、订户配置和部署编排。

## 本地配置

| 变量 | 使用位置 | 含义 |
| --- | --- | --- |
| `SMS_NCI` | Android 构建、Python 模组 | 目标 5G 小区的十进制 NCI |
| `SMS_PCI`、`SMS_ARFCN` | Python 模组 | 目标小区 PCI、NR-ARFCN |
| `ACN_ADB_SERIAL`、`ACN_ADB` | Python 模组 | 已授权设备序列号、ADB 路径（默认 adb），需要可用的 /dev/smd11 和 PDU 模式 |
| `ACN_LAB_IMSI`、`ACN_PEER_IMSI` | Python | 本端及对端的 15 位 IMSI，对端用于组网校验 |
| `ACN_CORE_SPKI` | Android 构建、Python 组网 | 核心网验签公钥，P-256、DER SubjectPublicKeyInfo 的单行 Base64 |
| `SMS_PING_IP`、`SMS_RESTORE_CID` | 可选 | 私网 Ping 目标，Python 监听器仅当后者为 1 时尝试恢复 CID 1 |
| `SMS_UE_SUPI`、`SMS_PEER_SUPI` | Bridge | 两个不同的实验 SUPI，格式为 imsi- 加 15 位 IMSI，inspect 只需前者 |
| `SMS_BRIDGE_ADDR` | Bridge | 对 SRF 可达的本机 IP:端口，不能使用通配地址 |
| `NAS_SRF`、`NAS_IDM`、`NAS_ACF`、`NAS_CSF` | Bridge serve | 对应网元的 IP:端口，需与可见的对端地址一致 |
| `NAS_SRF`、`NAS_CODEC` | Bridge inspect | 路由与编解码服务的 IP:端口 |
| `SMS_BRIDGE_IP` | ACF 扩展 | ACF 看到的桥接服务源 IP，不含端口 |

当前双端示例限定测试 PLMN 001/02，组网地址检查使用 10.60.0.0/16。实验短信服务地址、端口及字典是两端约定的一部分。修改时应同步更新端侧、桥接端和向量。请通过受控的本地环境提供参数。仓库不会自动加载 .env 文件。
