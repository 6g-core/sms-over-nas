# SRF 侧 SMS over NAS 演示（Rust）

这个示例将 SRF 的 SMS 路由规则与 Go Bridge 的传输处理放到同一个 Rust 进程。输入是已通过安全处理的明文 UL NAS Transport，输出是下行 NAS 报文和重组后的应用字节。默认处理器原样回送字节，便于逐字节验证。

## 运行

在此目录执行。首次构建由 Cargo 下载公共依赖。无需 SIM、私有源码、gRPC 或运行中的核心网。

```bash
cargo run --locked
cargo test --locked
# 可选，在 Linux 上使用 Python 3.10+ 验证两个实现的互操作性
python3 tests/python_interop.py -v
```

示例使用 MID `11223344`，应用消息长 267 字节。禁用压缩后分成 125、125、17 字节三片，按 2、0、0、1 到达。每次提交都产生 CP 与 RP 确认。第 0 片重复到达时，重组状态不变。第 1 片补齐后产生一次 `MESSAGE`。随后每收到一个匹配的 RP-ACK 才发下一片，最后输出 `DELIVERED`。默认示例的确认帧由本地测试代码提供。

## 读取自己的报文

`--stdin` 每行接收一条十六进制明文上行 NAS 报文，同一进程的所有行属于同一个 UE。下列命令把默认示例的上行帧及确认帧重放一次。

```bash
cargo run --quiet --locked | awk '$1 == "UL" {print $NF}' > target/uplink.hex
cargo run --quiet --locked -- --stdin < target/uplink.hex
```

| 输出 | 含义 |
| --- | --- |
| `PASS` | 未匹配 SMS 路由，其他业务可继续处理 |
| `DL <hex>` | 一条完整明文 DL NAS Transport，可能是 CP-ACK、携带 RP 结果的 CP-DATA，或携带 SMS-DELIVER 的 CP-DATA |
| `MESSAGE` | 解压、重组完成，包含 MID、上行编码、字节数及十六进制内容 |
| `REJECT` / `ERROR` | 不支持的内容、冲突片或输入格式错误 |
| `DELIVERED` / `FAILED` / `TIMEOUT` | 末片得到 RP 确认、收到 RP 错误、等待确认超时 |

`--stdin` 不自动生成确认，输入结束时也不会伪造完成事件。命令行只在处理报文时推进超时检查。嵌入程序应定期调用 `Session::tick`。输出包含完整载荷，建议使用测试数据。

## 代码入口

| 文件 | 负责的逻辑 |
| --- | --- |
| [wire.rs](src/wire.rs) | 匹配 `7e 00 67 02`，提取 SMS 容器，解析 CP、RP、SMS-SUBMIT 和 UDH，生成确认与 SMS-DELIVER |
| [codec.rs](src/codec.rs) | 按 MID 和片序号重组、冲突检测、重复抑制、zlib 及预置字典压缩 |
| [lib.rs](src/lib.rs) | 每个 UE 的接收上下文和下行发送状态机，公开 `route`、`reply`、`tick` |
| [main.rs](src/main.rs) | 处理输入和事件。在 `Event::Message` 分支把原样回送替换为自己的处理函数 |
| [protocol.rs](tests/protocol.rs) | 读取仓库内 7 组向量，验证分片、错误、超时和送达确认 |
| [python_interop.py](tests/python_interop.py) | 用 Python SDK 创建 SMS-SUBMIT，经 Rust 回送后用 Python 解码 SMS-DELIVER |

## 范围与约束

- 调用者为每个已验证的 UE 建立单独的 `Session`，传入明文 NAS。示例没有实现安全上下文、gNB 接入、注册流程、寻呼、SRF 的 gRPC 接口或路由下发。
- 只支持本项目的二进制 SMS 地址及目标端口 16002。每个 UE 最多同时重组 256 条消息，缺片保留 180 秒，已完成 MID 去重 600 秒。
- 每个 UE 只允许一条在途下行消息，等待每片 RP 确认的上限为 12 秒。忙时调用者负责排队。示例没有自动重传或持久化。
- 下行回送复用上行 MID。应用字节不经 ACN 解码。需要特定业务下行格式时，由调用者自行生成响应字节并交给 `reply`。CLI 使用固定的测试时间戳，库的调用者提供 7 字节 SCTS。
- [共享字典](../bridge/sms_v3.dict) 由编译器嵌入，无需 Go 工具链。请从仓库根目录克隆以保留字典和 [测试向量](../../docs/NAS-SMS-vectors.json)。
