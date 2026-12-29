# SMS over NAS

通过 5G 控制面上的二进制短信，双向传输应用自定义消息。端侧把字节流压缩并分片，网侧识别 SMS、重组消息并返回响应。空口使用标准短信流程，应用可以定义内层消息格式。

**[Rust 独立演示](core/srf-demo) · [Python SDK](sdk/python) · [Android 客户端](android) · [协议设计](docs/NAS-SMS-design.html) · [依赖清单](DEPENDENCIES.md)**

## 快速开始

安装当前稳定版 Rust 和 Cargo 后运行以下命令。首次构建会下载公共依赖。演示完全在本机处理报文，无需手机、SIM、ACN 或私有核心网。

```bash
git clone https://github.com/6g-core/sms-over-nas.git
cd sms-over-nas
cargo run --locked --manifest-path core/srf-demo/Cargo.toml
```

默认发送 **267 字节**，拆成 3 片。示例故意让第 2 片先到，并重复第 0 片。输出中可看到以下过程，完整十六进制报文已省略。

```text
UL index=2 count=3
UL index=0 count=3
UL index=0 count=3
UL index=1 count=3
MESSAGE mid=11223344 codec=01 bytes=267
...
DELIVERED
```

`MESSAGE` 仅出现一次，表示重组完成。下行逐片收到 RP 确认后输出 `DELIVERED`。如需输入自定义报文或替换回送函数，请看 [Rust 使用说明](core/srf-demo/README.md)。

## 消息路径

```mermaid
flowchart LR
    A["Python SDK / Android"] -->|"编码、压缩、分片"| B["二进制 SMS"]
    B -->|"UL NAS Transport"| C["SRF 识别 SMS"]
    C --> D["解析 CP / RP · 重组"]
    D -->|"完整字节流"| E["应用处理"]
    E -->|"响应字节"| F["分片 · SMS-DELIVER"]
    F -->|"DL NAS Transport"| A
```

**离线演示**由 Rust 在一个进程里执行 SMS 路由、桥接和回送。**实验网集成**由真实 SRF 将 SMS 交给 Go Bridge，后者解析 CP、RP、TPDU 与端口头，并按业务调用 IDM 或 ACF。两种实现共用分片格式和压缩字典。传输确认与应用响应分别处理。

## 仓库导航

| 目录 | 内容 | 使用条件 |
| --- | --- | --- |
| [core/srf-demo](core/srf-demo) | Rust 路由与传输示例、十六进制输入、端到端回送 | Rust 和 Cargo，使用公开依赖 |
| [sdk/python](sdk/python) | 帧编码、PDU、重组、模组 AT 通道、Agent SDK 扩展 | Linux 下的编解码只用 Python 标准库 |
| [android](android) | Java 客户端、收发窗口、设备发现、组网、记录和 Ping | 可独立构建未签名 APK |
| [core/bridge](core/bridge) | Go 桥接、SMS 确认、分片处理、路由与回传 | 需要匹配的核心网 API 和 ACF 模块 |
| [core/acf-overlay](core/acf-overlay) | ACF 解散组网扩展 | 以 Go overlay 叠加到外部 ACF 源码 |
| [docs](docs) | 中文协议规格书、样例和编码向量 | [下载 HTML](https://raw.githubusercontent.com/6g-core/sms-over-nas/main/docs/NAS-SMS-design.html) 后用浏览器打开 |

## 离线验证

在干净的 Linux Python 3.10+ 环境，从仓库根目录运行。无需 SIM、ADB 或核心网，不会发送短信。

```bash
# Rust 协议与状态机
cargo test --locked --manifest-path core/srf-demo/Cargo.toml
# Python 编码和重组
export PYTHONPATH="$PWD/sdk/python/src"
python3 -m unittest discover -s sdk/python/tests -v
# Python 生成上行 PDU → Rust 重组并下发 → Python 解码校验
python3 core/srf-demo/tests/python_interop.py -v
```

```python
from agent_sdk.sms_nas import split, unpack

payload = bytes(range(256))
parts = split(0x11223344, payload, v2=True, v3=True)
assert len(parts) == 3
for part in parts:
    print(part[:8].hex(), len(part) - 8)
assert unpack(parts[0][1], b"".join(p[8:] for p in parts)) == payload
```

## 分片格式

目标端口 16002 承载分片消息。Go 版本另用 16001 处理探测与单条控制消息。每条二进制短信的 TP-UD 最多 140 字节。端口 UDH 用 7 字节，应用分片头用 8 字节，每片剩余 **125 字节**。分片头多字节字段按网络字节序编码。

| 片内偏移（不含 UDH） | 字节数 | 内容 |
| --- | ---: | --- |
| 0 | 1 | 标记 0x41 |
| 1 | 1 | 版本 0x01 / 0x02 / 0x03，0x82 为 zlib，0x83 为带字典的 zlib |
| 2–5 | 4 | MID，同一条逻辑消息的所有片共用 |
| 6 | 1 | Index，从 0 开始 |
| 7 | 1 | Count，1 至 255 |
| 8 起 | 1–125 | 数据，非末片固定 125 字节 |

单条内层消息上限为 31,875 字节，压缩前也执行长度检查。先压缩再分片，只有能减少短信条数才压缩。接收端在同一对端的上下文中按 MID 聚合，按 Index 拼接。相同重复片不会多计，冲突片报错，缺片时等待到期。协议字段、异常和业务样例见 [设计文档](docs/NAS-SMS-design.html)。

## 接入实验网前

- 本项目包含自研部分。完整业务路径依赖外部 Agent SDK、定制核心网和实验网络配置，详见 [依赖清单](DEPENDENCIES.md)。
- 示例限定实验 PLMN、指定小区和专用订户。Android 和模组示例可能收发真实短信、自动答复邀请或处理本地短信存储。只在受控环境中运行。
- 桥接服务使用明文 gRPC 和来源地址检查。服务应位于隔离的可信网络内。运行 `serve` 会向 SRF 注册 SMS 路由，可能影响同网其他订户。
- 本仓库不附带 SIM 数据、信任密钥、签名文件、抓包、生产配置或运行记录。请勿提交这些文件。
