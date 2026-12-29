# SMS over NAS

在隔离的 5G 实验网中，用二进制短信双向传递应用定义的信令。端侧负责消息编码、压缩与分片，核心网的桥接服务负责确认、重组和分发。基带和 Android 仍按标准短信流程发送，应用没有直接注入空口 NAS PDU 的权限。

[协议设计与报文示例](docs/NAS-SMS-design.html) · [编码向量](docs/NAS-SMS-vectors.json) · [外部依赖与集成](DEPENDENCIES.md)

```text
Python / Android                                    核心网
应用请求 → 内层消息 → 压缩与分片 → 二进制 SMS → UL NAS Transport
                                                     ↓
                                         SRF → Go Bridge → IDM / ACF
                                                     ↑          │
应用回调 ← 按 MID 重组 ← 二进制 SMS ← DL NAS Transport ← 业务结果 ┘
```

SRF 按外层 SMS 类型路由。桥接服务解析 CP、RP、TPDU 和 UDH，将重组后的内层消息交给对应服务。CP/RP 确认和应用层响应分开处理。端口 16002 承载分片消息，16001 用于实验探测及单条控制消息。

## 从哪里开始

| 目录 | 内容 | 可独立使用的范围 |
| --- | --- | --- |
| [sdk/python](sdk/python) | 帧编码、PDU、重组、模组 AT 通道、Agent SDK 扩展 | Linux 下的编解码只用 Python 标准库 |
| [android](android) | Java 客户端、收发窗口、设备发现、组网、记录和 Ping | 可独立构建未签名 APK |
| [core/bridge](core/bridge) | Go 桥接、SMS 确认、分片处理、路由与回传 | 需要匹配的核心网 API 和 ACF 模块 |
| [core/acf-overlay](core/acf-overlay) | ACF 解散组网扩展 | 以 Go overlay 叠加到外部 ACF 源码 |
| [docs](docs) | 中文协议规格书、样例和编码向量 | 下载 HTML 后可离线浏览 |

## 离线运行

在干净的 Linux Python 3.10+ 环境，从仓库根目录运行。无需 SIM、ADB 或核心网，不会发送短信。

```bash
PYTHONPATH=sdk/python/src python3 -m unittest discover -s sdk/python/tests -v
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

## 一片如何表示

每条二进制短信的 TP-UD 最多 140 字节。端口 UDH 用 7 字节，应用分片头用 8 字节，每片剩余 **125 字节**。分片头多字节字段按网络字节序编码。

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
