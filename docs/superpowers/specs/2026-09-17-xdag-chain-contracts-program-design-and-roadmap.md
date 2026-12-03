# XDAG 原生智能合约（Chain 链）总体详细设计与实施规划

> 状态：设计稿 v1（2026-09-17）。实施进度见 §0，以 2026-11-07 的代码为准。
> 定位：本文是 **SP0b 至 SP5（含 v2 展望）的实施级总体设计与路线图**。它以已建成的 SP0a 为基线，把总规格 `2026-09-13-xdag-chain-contracts-design.md`（架构与协议规则的真相源）展开到接口、数据结构、算法、测试与任务分解的粒度，并给出里程碑与门禁。
> 真相源规则：协议规则以总规格为准；SP0a 已建成部分以 `2026-09-13-xdag-chain-sp0a-block-format-and-l1-hooks-design.md` 为准；本文与二者冲突时，本文让位并需修订。各子项目开工前仍要走 brainstorming → 子项目 spec → writing-plans 的流程，本文的设计是那一步的起点而非替代。
> 术语：2026-09-17 起 lane/通道 统一改称 chain/链（应用链）；主链、分片链的用法不变。

---

## 0. 阅读指引

| 读者 | 建议阅读 |
|------|---------|
| 想了解整体路线与排期 | §1、§3、§13、§14 |
| 要开工 SP0b | §2、§5 |
| 要开工 SP1（执行引擎） | §2、§3、§4、§6、§11 |
| 要开工 SP2 / SP3 | §6.4–§6.6、§7、§8、§11 |
| 要开工 SP4 / SP5 | §9、§10、§15 |
| 评审共识安全 | §3、§6.7、§8.4、§11.3、§14 |

约定：`SPx-y` 表示子项目 x 的第 y 个可独立交付的切片；"handler" 指 `io.xdag.chain.l1.ChainKindHandler` 的实现；"执行者"指订阅了某链并计算其状态的节点进程内组件；"共识路径"指 `BlockchainImpl.setMain/applyBlock/unApplyBlock/unSetMain` 及其钩子；"节点本地"指不影响 `CHAIN_L1` 状态哈希与任何全网可见判定的逻辑。

### 完成进度（2026-11-07）

| 切片 | 状态 | 已落地 | 还没有 |
|------|------|--------|--------|
| SP0a | 完成 | 块格式、`CHAIN_L1`、钩子、快照三目录 | — |
| SP0b-1 | 完成 | 基准、G1/G2/G9/G10、修复命令 | — |
| SP0b-2 | 完成 | 锁外预验证与批量落盘。本切片中位 7157 块/s | 10k 门禁是 §5.2.1 关的，不是这一节 |
| SP0b-2b | 完成 | 中位 19687 块/s，锁内均值 42–49 µs | — |
| SP0b-3 | 完成 | 分队列孤块池、配额、TTL、导入期费率、不挖矿留分片 | `removeWorst.d125` 的约 1.5 µs 残差未拆 |
| SP1-1 | 完成 | Chicory 1.7.5，`io.xdag.chain.exec.wasm` | — |
| SP1-2 | 完成 | `StateTree` 的 get/put/remove；`OutboxMap`；`WitnessRecorder`（同 key 只计一次，`estimateFromGas` = gas/10 + 32KiB）；`ChainExecStore`（`CHAIN_EXEC`，快照页键多一个 `page u32`）。§8.3 不等式在 `StateAndWitnessTest` | 哈希函数仍是无状态的 `SparseMerkleTree` |
| SP1-3 | 完成 | `InputStreamBuilder`（奖励在前，高度上可交付的出箱条目展开成 `recv`，再是调用）；`ChainExecutor.step/apply`（预扣、回滚帧、退款、`C_k`，奖励把费用池划给认证者）；`ExecChangeSet` 记每个 seq 的前像；`ChainExecDriver` 跟 `onSetMainEnd`，源出箱还没执行就等。根与承诺钉在 `ChainExecutorTest`。`MessageFlowTest` | — |
| SP1-4 | 完成 | 变更集只留最近 `K=128`（`CHANGESET_WINDOW`）。`seq % 64 == 0` 把全量 KV 写成 `0x04` 快照页。窗口外的 seq 从快照页装回，根与当时的状态根一致。`onUnsetMain(h)` 把已执行到该高度的订阅链滚到 `h-1`，缺变更集才停住。`setPending` 在副本上跑未确认调用，不写 `CHAIN_EXEC`；`pending` 视图和 `estimateGas` 读这份副本。节点从当前 top 按 `applyBlock` 的后序收集 CALL（`PendingCalls`）。`RetentionTest`。已决：不在候选主链上的孤块不进这份 pending，不改 `PendingCalls.dfs` | — |
| SP1-5 | 完成 | 同一笔 `storage_set` 在解释器和编译模式上根与承诺都是 `ChainExecutorTest` 的钉。编译器抛异常时 `PreparedModule.fellBack()`，解释器接着跑，根不变。节点执行用 `ChicoryEngine.compiler()`，仲裁仍是解释器。`transfer_from_caller` 三轮中位：解释器 14814 调用/s，编译 15376 调用/s。SHA-256 一次 161 ns，256 次 9208 ns，约占一笔转账的 14%。E10 定死继续用 SHA-256。`GasSchedule.V1` 不改。`TwoModeTest`、`ExecBenchTest`。见 `docs/benchmarks/2026-11-08-sp1-5-exec.md` | — |
| SP2 | 完成 | `ClaimHandler`（`l1/handlers`）；`ClaimVerifier` / `ClaimProof` / `OutboxEntry` / `WithdrawOutbox` / `AnchorRecord` / `SettlementJournal` / `VaultLedger`（`asset/`）；`BlockchainImpl.chainTransfer`。0x06 只读（`FINAL` 才放行），0x08 `src‖dst‖index`，0x10 journal 进状态哈希。证明体版本 1。`ClaimFlowTest` | 已决：`ClaimHandler` 必须传入 `WithdrawWindow`。生产路径用 `WithdrawWindow.of`。`ClaimFlowTest` 显式传 `WithdrawWindow.unlimited()` |
| SP3 | 完成 | `BondHandler` / `AnchorHandler` / `ChallengeHandler`；`HeightTriggers`、`AnchorPublisher`、`DueSegments`、`RewardInputs`（`anchor/`）；`Witness`、`Arbiter`、`E2Replay`、`WitnessBackedStore`、`VerdictCache`、`Challenger`、`InputIndex`（`fraud/`）。E1/E2/E3 都实判。可交付高度上的出箱条目跑 `recv`。源锚定否决后 `onSourceVoided` 把消费链滚回交付前，并把 0x0B 游标退回。`E2ArbitrationBenchTest` 在 `maxCallGas` 下单次仲裁 < 2 s。`AnchorFlowTest`、`E2FlowTest`、`MessageFlowTest` | 已决：`D == W` 不回滚，原因在 `ChainExecDriver`。不拉起 `xdagj-devnet`。D=0、D=W、罚没以 `ThreeNodeDrillTest` 和 `AnchorFlowTest.slashBadCall` 为准 |
| SP4 | 完成 | 订阅集合已经进 `ChainExecDriver`，执行器只跑订阅链。`0x1B–0x1F`；快照页与 SMT 根校验；四种证明体；`Delivery` 的 HOLD；未 `open` 的回复丢弃，每方向最多 64 条；拉取默认 8 MiB。`SegmentIntake` 验过段证明后写入出箱。握手完成后 `ChainPull.wire` 自己发 `0x1E`，同一 request id 等 `0x1F`。有 FINAL 锚定时 `SnapshotSync.gather` 把页装进执行器，根对上才从该 seq 之后接着跑；拉不到就从创建高度重放。`ThreeNodeDrillTest`：D=0 发 `0x1E` 后跑 `recv`，D=W 在 FINAL 之前余额为 0，之后入账；`AnchorFlowTest.slashBadCall` 把坏锚定罚没。`ChainPullTest`、`DeliveryFetchTest`。2026-11-09 `sh docker/up.sh` 退出 0 | 已决：不拉起 `xdagj-devnet`。有 `chain create` 块之前算不出 `chainIdOf`，conf 继续用字面量链号 |
| SP5 | 部分 | `ChainApi` 挂在现有 JSON-RPC 上。激活前 `inactive`。`pending` 是已执行的头加上未确认调用的副本，不写主状态。`anchored` / `final` 在锚定 seq 上读余额、状态和证明，变更集只在副本上撤销；窗口外的 seq 用快照页。`query` 在 `ContractRecord.deployHeight > seq` 时返回 null。回执带 seq 和事件；确认级按锚定覆盖面写成 `confirmed` / `anchored` / `final`。`chain_buildClaim` 拼版本 1 的 `ClaimProof`。`/chain` WebSocket 推 `receipts` / `events` / `anchors`。`AbiCodec` 是小端紧凑编码。telnet `chain` 能读，也能用钱包账户签名 `call|create|deploy|bond|unbond|challenge` 以及长参数的 `anchor`/`claim`（`ChainCli.Signer`），块交给 `submitBlock`。`ChainApiTest`、`AbiCodecTest`、`ChainCliSignTest`、`HistoricalQueryTest` | 已决：合约地址是 `sha256("xdag-contract" ‖ 部署块哈希)[0..20]`，每笔 DEPLOY 是新地址，`putContract` 不改写另一行。`queryAt` 在 `deployHeight > seq` 时返回 null，表示那时还没有这份合约。不加 `0x11`。`tools/xdag-contract` 与 `tools/xdag-client` 已钉 ABI，并组 `chain_getBalance` / `chain_query` / `chain_sendCall`。`#[xdag::contract]` 在内存宿主上分发 selector。SDK 的三个 wasm 是旧夹具，selector 0，不是链上 ABI，`ReferenceDappsTest` 跑它们，`SdkDeployTest` 经 `chain deploy` 组块后拼回原字节再跑。`tools/xdag-wasm` 用 rustc 编出 token、pool、inbox，`RustWasmTest` 在编译器上跑 mint、transfer、balanceOf、Transfer、swap、ping，并把 token 经 `chain deploy` 拼回原字节。行内 CALL、超过 256 字节的 CALL 分片链，以及 DEPLOY、ANCHOR、CLAIM、CHALLENGE 由 Rust 和 TypeScript 组出，与 `ChainBlockBuilder` 一致（`ClientCallSignTest`、`ClientExtSignTest`）。客户端源是 `tools/xdag-client/abi.ts`。**M6 完成** |

里程碑：M1、M2、M3、M4、M5 完成。M3 的执行中位是解释器 14814 调用/s、编译 15376 调用/s，导入门禁仍是 19687 块/s。M5：已决不拉起 `xdagj-devnet`。2026-11-09 对上过 8001 之后已停。D=0、D=W、罚没以 `ThreeNodeDrillTest` 和 `AnchorFlowTest.slashBadCall` 为准。M6 完成：`#[xdag::contract]` 在内存宿主上分发 selector。手写 wasm 是旧夹具，selector 0，不是链上 ABI，由 `ReferenceDappsTest` 跑。`tools/xdag-wasm` 用 rustc 编出另外三份，`RustWasmTest` 在编译器上跑 mint、transfer、balanceOf、Transfer、swap、ping，并把 token 经 `chain deploy` 拼回原字节。客户端源是 `abi.ts`。行内 CALL、超过 256 字节的 CALL 分片链，以及 DEPLOY、ANCHOR、CLAIM、CHALLENGE 由 Rust 和 TypeScript 组出，与 `ChainBlockBuilder` 一致（`ClientCallSignTest`、`ClientExtSignTest`）。M7 完成：`ActivationObservation.fromReport` 用 `ChainConsistencyCheck` 的 stuck 数当命中。`activation watch` 在未来高度、H 前后两份不同快照、零命中、一次挑战和 28 天齐了才回答 `ready`；`activation mainnet` 才回答 `allowed`。不写高度。testnet / mainnet 仍是 `Long.MAX_VALUE`，28 天没有在共享网上走过。

---

## 1. 目标、成功判据与退出标准

### 1.1 v1 上线定义（Definition of Done）

v1 = 链合约在 testnet 激活并稳定运行一个观察期后，主网以硬分叉高度激活。上线前必须同时满足：

1. **共识安全**：SP0a–SP3 的全部共识规则在两类节点（全量、快照启动）上判定一致；随机 reorg 属性测试（§12）在所有子项目通过；对抗测试证明三类错误锚定（E1/E2/E3）必被挑战成功、正确锚定不可被成功挑战。
2. **经济闭环**：存入 → 执行 → 提现 / 跨链转值 → CLAIM 的守恒不变量 I1–I3 在随机操作序列下恒成立；罚没与押金流转正确。
3. **可运营**：节点在 `chain.subscribeAll` 过渡模式下能跟上 testnet 负载；快照三目录流程有运维文档与端到端测试；启动一致性检查与修复命令可用。
4. **可开发**：`chain_*` RPC、Rust SDK、客户端库、CLI 与三个参考 DApp 可用；ABI 附录固化。
5. **性能门槛**：L1 导入 ≥ 10k 块/s/节点（合成负载，§5.1 基准定义）；单链执行 ≥ 2k 调用/s（简单转账合约）；单次仲裁 ≤ 2 s（`maxCallGas` 上限下）。数字在 SP1/SP3 基准后可以修订，但修订必须写进本文 §13 的门禁。

### 1.2 非目标（v1）

与总规格 §1.2 一致：不做原子跨链、不做 EVM 兼容、不做 DA 采样、不改主链节奏、不做链级治理。

### 1.3 退出标准与回退

- 任一子项目的对抗测试无法闭合（例如 E2 仲裁不能在 `maxCallGas` 内有界完成）→ 冻结该子项目，回到本文 §14 的决策项，不带着已知漏洞进入下一子项目。
- testnet 观察期内出现共识分歧 → 修复 + 快照重发 + 延后主网激活高度；不允许"带病激活"。

---

## 2. 已建成基线（SP0a 竣工，分支 `dev-dag-contract`）

### 2.1 交付物

| 包 | 内容 | 状态 |
|----|------|------|
| `io.xdag.core` | `XDAG_FIELD_EXT (0x0F)`、`Block.extFields/getBlockLinks/setType 预算断言`、`BlockchainImpl` 五个钩子 + 构造器内装配处理器 + 快照门 | 已合入 |
| `io.xdag.chain.ext` | 七种 kind 的编解码（`CallExt/DeployExt/ChunkExt/AnchorExt/BondExt/ChallengeExt/ClaimExt`）、`ChunkChain`（装配、宽松计数、年龄规则）、`ChunkChainBuilder`、`ChainBlockBuilder`、`ChainBlockClassifier` | 已合入 |
| `io.xdag.chain.l1` | `ChainL1Store/Batch/Keys`、记录类型、`ChainL1Processor`、`ChainL1Hooks`、`ChainKindHandler`、`ApplyContext`、`ChainIds`、`ChainL1SnapshotGate` | 已合入 |
| `io.xdag.chain` / `config` | `ChainActivation`、`ChainSpec`（四个共识参数 + 启动校验 + 覆盖告警） | 已合入 |
| `Kernel` | `chainL1Store` 生命周期、`chainKindHandlers` 注册表（构造 `BlockchainImpl` 之前放入） | 已合入 |
| 测试 | 22 个测试类，全量 383 绿；`ChainL1TestBase`（真实 `BlockchainImpl` + RocksDB + 受控难度伪 PoW + 分叉盐） | 已合入 |

### 2.2 后续子项目必须遵守的既成规则

1. **P1**：EXT 永不影响 L1 有效性；`tryToConnect` 不读 EXT。
2. **P2**：链语义只在 `mainNumber ≥ activationHeight` 的 `setMain` 内解释；处理器在 `BlockchainImpl` 构造器里从 `kernel.getChainL1Store()` 装配，先于 `startCheckMain`。
3. **P3**：每个写操作有成对反写；卸载顺序是应用顺序的严格逆序；已知缺口 G1/G2 由 SP0b-1 关闭。
4. **P4**：解码永不抛异常（`ExtResult`）；记录损坏是故意的 fail-stop。
5. **P5**：每个应用/卸载块恰好一个 `CHAIN_L1` batch；handler 写入处理器给的批次。
6. **P6**：钩子与 `RawBlockLookup` 只接受原始块（`getBlockByHash(h, true)`）。
7. 年龄规则 `epoch(chunk) ≥ epoch(paying) − 1`；代码链先装配后计数；参数链从不在 L1 装配，费用基数是宽松计数。
8. 金库支付只认 `XDAG_FIELD_OUTPUT`；一个块的每个命中金库的输出各产生一条输入记录；索引按 (chain, height) 递增。
9. 新链 DEPLOY 强制 `1 ≤ maxCallGas ≤ 10,000,000`，先于代码链检查。
10. `CODE (0x03)` 与 `CODE_REF (0x0D)` 分离；引用计数从不写 0。
11. `ChainKindHandler` 注册只能通过 `Kernel.getChainKindHandlers()` 在构造 `BlockchainImpl` 之前完成；`onUnapplied` 可能收到从未 `onApplied` 的块，实现必须以自己的记录为准做幂等撤销。
12. 快照三目录；`ChainL1SnapshotGate` 是每次快照启动的第一条语句；标记路径必须证明"同一快照 + 本地未漂移"。
13. `chain.activation.height`、`chain.chunk.maxPerChain`、`chain.wasm.maxBytes`、`chain.chunk.feeMilliXdag` 是共识参数，共享网络上绝不设置；不往任何 `.conf` 里加 `chain.*` 键。
14. 已决：合入 `develop` 前归档 dev-evm。本分支不重编码 `0x0F`，不删任何分支。

### 2.3 转交工单

| 工单 | 归属 |
|------|------|
| G1 `ref == null` 卡死主块可修复；G2 启动时 `CHAIN_L1` vs `BLOCK` 一致性检查 | SP0b-1 |
| G9 `makeSnapshot` 端到端测试；G10 随机 reorg 属性测试 | SP0b-1 |
| G7 `copyFile` 吞异常；G8 `RocksdbKVSource.init` 泄漏 | SP0b-1（顺手） |
| G3/G4/G5/G6 | 不阻塞任何子项目；SP0b-2 触碰 `Kernel`/`BlockchainImpl` 构造器时顺手处理 G3/G5 |

---

## 3. 全局架构与不变量（实施视角）

### 3.1 组件与所属子项目

```
                 ┌────────────── 共识路径（所有节点，SP0a/SP2/SP3） ──────────────┐
NEW_BLOCK ─► 导入流水线(SP0b) ─► tryToConnect ─► setMain/applyBlock ─► ChainL1Processor ─► ChainKindHandlers
                                                                        │  CALL/DEPLOY 归属   │  BOND/ANCHOR/CHALLENGE/CLAIM
                                                                        ▼                    ▼
                                                                   CHAIN_L1（全网小状态，进状态哈希）
                                                                        │ 输入索引 0x0C/0x07
                 ┌────────────── 执行路径（订阅节点，SP1/SP4） ──────────────┐
                 │  InputStreamBuilder(chain, h) ─► ChainExecutor ─► CHAIN_EXEC（本地大状态）
                 │        ▲ 已交付段（跨链）          │ C_k / stateRoot / outbox
                 │        └── 证明拉取 0x1E/0x1F        ▼
                 │                              AnchorPublisher（认证者，SP3） ─► ANCHOR 块 ─► L1
                 │                              Challenger（SP3） ─► CHALLENGE 块 ─► L1 仲裁
                 └── chain_* RPC / SDK / CLI（SP5）
```

### 3.2 三条分界线

| 分界 | 一侧 | 另一侧 | 判据 |
|------|------|--------|------|
| 共识 / 节点本地 | `ChainL1Processor`、handlers、`CHAIN_L1`、仲裁算法 | 导入流水线、孤块池、执行者、RPC | 是否影响 `CHAIN_L1.stateHash()` 或任何全网可见的判定 |
| L1 状态 / 链状态 | `CHAIN_L1`（小、全网、进快照哈希） | `CHAIN_EXEC`（大、只有订阅者、可重建） | 链状态是 L1 历史的纯函数，丢了可以重放 |
| 主锁内 / 主锁外 | `setMain` 内的钩子与仲裁应用 | 预验证、裁决预计算、执行、锚定发布 | 锁内只做 O(点查) 与已缓存结果的应用 |

### 3.3 全局不变量（每个子项目的属性测试都要覆盖自己涉及的部分）

- **N1 确定性**：`CHAIN_L1` 状态是主链历史的纯函数；执行路径 `S(L, h)` 是 L1 历史的纯函数。禁止：时钟、随机、孤块池内容、同步状态、非 `ChainSpec` 配置。
- **N2 对称**：`apply → unwind → apply` 与直接 `apply` 得到逐字节相同的 `CHAIN_L1` 与 `CHAIN_EXEC`。
- **N3 有界**：主锁内每高度的额外工作 ≤ `maxChallengesPerHeight × 仲裁上限` + O(输入数) 点查。
- **N4 守恒**：I1–I3（总规格 §11）。
- **N5 两类节点等价**：全量节点与快照启动节点对同一块得到相同裁决。

---

## 4. 模块与包结构规划

```
io.xdag.chain
├── ext/            已建成：编解码、分片链、构建器、分类器
├── l1/             已建成：CHAIN_L1、处理器、钩子、快照门
│   └── handlers/   已建成 ClaimHandler（SP2），BondHandler、AnchorHandler、ChallengeHandler（SP3）
├── ingest/         已建成（SP0b-2/3）：PreValidator, IngestPipeline, ChunkFeePolicy
├── orphan/         已建成（SP0b-3）：ChainOrphanPool
├── repair/         已建成（SP0b-1）：ChainConsistencyCheck, ChainRepairTool
├── exec/           已建成 ChainExecStore（SP1-2），ChainExecutor, InputStreamBuilder, ChainLedger, ChainExecDriver（SP1-3），ExecChangeSet（K=128，SP1-4），PendingCalls（软预执行），SegmentProofs、SegmentIntake、WireProofs（SP4）
│   ├── wasm/       已建成（SP1-1）：WasmEngine, ChicoryEngine, ModuleValidator, GasInstrumenter, HostAbi
│   └── state/      已建成（SP1-2）：SparseMerkleTree, StateTree, Mmr, OutboxMap, WitnessRecorder
├── anchor/         已建成（SP3）：BondVault, BondAccount, AnchorHead, AnchorBody, CommitmentChain, SegmentCursor, ChallengeRecord, TriggerList, TriggerOps, WithdrawWindow, HeightTriggers, DueSegments, RewardInputs, AnchorPublisher
├── fraud/          已建成（SP3）：Witness, Arbiter, E2Replay, WitnessBackedStore, VerdictCache, Challenger, InputIndex。缓存由 `BlockchainImpl.precomputeChallenge` 在进锁前填
├── asset/          已建成（SP2）：VaultLedger, WithdrawOutbox, OutboxEntry, ClaimVerifier, ClaimProof, AnchorRecord, Settlement, SettlementJournal
├── p2p/            SP4：ChainSubscriptions, ChainExchange, ChainPull, SnapshotPages, SnapshotSync, ProofBodies, ChainRecords, Delivery。消息在 io.xdag.net.message.chain。三个矿池见 `docker/`
├── abi/            已建成（SP5）：AbiCodec
└── rpc/            部分（SP5）：ChainApi, ChainView, ChainInactive, ChainFeed, ChainCli（含 Signer）, ChainRequestHandler, ChainSocket。未建：Rust SDK、DApp
```

### 4.1 关键接口边界（草案，SP 开工时在子项目 spec 里定稿）

```java
// SP1 —— 执行器只依赖这个接口，Chicory 可替换（E4）
interface WasmEngine {
    PreparedModule prepare(Bytes32 codeHash, Bytes wasm) throws InvalidModuleException;   // 验证 + 插桩 + 缓存
    ExecResult execute(PreparedModule m, String export, HostContext ctx, long gasLimit);   // 每次新 Instance
    boolean isInterpreterMode();                                                          // 仲裁强制 true
}

// SP1 —— 链状态存取（SMT 之上）
interface ChainStateStore {
    Optional<Bytes> get(Bytes32 key);           // key = sha256(contract ‖ userKey)
    void put(Bytes32 key, Bytes value);
    void remove(Bytes32 key);
    List<Entry> scan(Bytes prefix, int max);    // 有界
    Bytes32 root();
    WitnessRecorder recorder();                 // 记录读集/写集与见证字节数
}

// SP1 —— 输入流
interface InputStreamBuilder {
    List<ChainInput> inputs(Bytes chainId, long height);   // systemInputs ++ delivered ++ confirmed，只读 CHAIN_L1
}

// SP2/SP3 —— 共识侧 handler（已建成的接口）
interface ChainKindHandler {
    void onApplied(Block block, Classified c, ApplyContext ctx, ChainL1Batch batch);
    void onUnapplied(Block block, Classified c, ChainL1Batch batch);
}

// SP3 —— 仲裁（共识；锁外预计算与锁内重算共用）
interface Arbiter {
    Verdict verify(Bytes32 challengeHash, ChallengeExt ch, WitnessV1 w, ChainL1View l1);   // 纯函数
}
```

---

## 5. SP0b：导入流水线、孤块池与加固（节点本地）

SP0b 切成三个可独立交付的切片，顺序固定：**SP0b-1 基准 + 加固 → SP0b-2 流水线 → SP0b-3 孤块池与费率策略**。SP0b-1 的基线数据决定 SP0b-2 的切分；SP0b-2 的结果决定 SP0b-3 是否需要更激进的配额。

### 5.1 SP0b-1：导入基准 + G1/G2/G9/G10（已确认方案；**已实施，见 SP0b-1 规格与计划**——`2026-09-17-xdag-chain-sp0b1-benchmark-and-hardening-design.md` v2 是竣工版，本节保留原方案，与实现不一致处以该规格为准）

**A. `L1ImportBenchmarkTest`（测试侧，黑盒）**

- 继承 `ChainL1TestBase`；`Assume.assumeTrue(Boolean.getBoolean("xdag.bench"))`，默认跳过；无新依赖。
- `BenchWorkload`：K 个 `ECKeyPair.generate()` 发送方，`addressStore.updateBalance` 注资；固定种子生成 N 个块：普通转账 / 内联 CALL / 3 片参数链 CALL / 长代码链 DEPLOY，默认比例 60/25/10/5，可配；nonce 递增，块时间落在同一纪元；先全部构建再计时。
- 测量：① `tryToConnect` 直连（全部 `IMPORTED_NOT_BEST`）；② `SyncManager.validateAndAddNewBlock`（含重解析）；③ 确认路径（每 2000 块出一个主块并 `confirm`）。三轮取中位数，报 p50/p95 与块/s。
- 阶段重演（同一批块，测试侧单独计时）：解析、`canUseInput` 验签、引用点查、`saveBlock`。给出占比估计。
- 输出：控制台表 + `target/bench/*.json`；基线写入 `docs/benchmarks/<date>-l1-import-baseline.md`（含机器信息）。不改 `BlockchainImpl`。

**B. 一致性检查（G2）与卡死主块（G1）**（设计已由用户于 2026-09-17 逐节确认，细节见 SP0b-1 规格 §3.2–§3.4）

- **G1 根治**：`setMain` 在 `applyBlock` 之前就 `updateBlockRef(block, self)`（结尾那句保留，幂等）。DFS 中途抛异常留下的主块因此 `ref == self`，`unApplyBlock` 能正常处理它；"永远 unwind 不了"的状态不再产生。`ref` 只在本地 `BlockInfo`，不进任何哈希。
- **G2 标记**：`BlockStore` 新增节点本地键 `LAST_COMPLETED_MAIN`（INDEX 列，as-built 键 `0xb0`）：`setMain` 的两个正常出口写 `h`（异常路径不写，不在 `finally`）；`unSetMain` 末尾写 `max(0, h − 1)`；快照重灌分支写 `xdagStats.nmain`。as-built 另有 `MAIN_IN_FLIGHT`（`0xc0`，op 字节 + 高度）在 `setMain`/`unSetMain` 入口写、正常结束时清，且每次写标记前先持久化 `XdagStats`。不放在 `CHAIN_L1`（免去状态哈希与快照门的排除逻辑）。
- `ChainConsistencyCheck.run(blockStore, stats, spec, window)`：放在 `BlockchainImpl` 构造器、快照分支与统计加载之后、装配处理器之前。as-built 四条规则（SP0b-1 规格 §3.3）：in-flight 记录；`标记 < nmain` → 未完成的 `setMain`（受窗口约束）；`[max(1, nmain − window), nmain + 64]` 内统计之上的主块；同一扫描内 `BI_MAIN` 已置而 `ref == null` 的主块 → 旧版遗留卡死。扫描**不**按激活高度钳制（主链事实，与 chain 协议无关）；标记缺失 → warn 并初始化为 `nmain`；命中即抛 `IllegalStateException`（`Kernel.enterRepairMode()` 下只记录报告）。`window` 默认 128（`chain.consistency.window`，节点本地）。**检测即停机的启动门已实施**（`ConsistencyGateTest`）。

**C. 修复命令 `XdagCli --repairchain [dry-run|force|reinit-marker]`（已实施，as-built 见 SP0b-1 规格 §3.4）**

- 模式是位置参数：无参 = 真修复；`dry-run` 只打印计划、不写（唯一例外：这次启动为无标记的旧库初始化了标记）；`force` 允许回滚到比 `chain.consistency.window` 更深的目标；`reinit-marker` 只为降级陷阱存在——不核验、不回滚，把标记改成持久化的 `nmain`，并**拒绝**抹掉 in-flight `unSetMain` 记录。
- 退出码：**0** = CLEAN / REPAIRED / PLANNED（含 `reinit-marker` 后 re-check clean）；**1** = REFUSED（需要 `force`）；**2** = UNREPAIRABLE（半途 unwind 已开始反向、原始字节缺失、修复后仍不一致、`reinit-marker` 被拒或 re-check 不 clean → 从快照恢复）；**3** = 未启动（未知模式、钱包缺失/锁定/打不开）；**4** = 开库后运行失败（典型：节点仍在跑，RocksDB `LOCK`；打印根因与"先停节点"提示）。
- 组装：`RocksdbFactory` 开库，`BlockStoreImpl.forNode`（绝不用构造器）+ `AddressStoreImpl` + `OrphanBlockStoreImpl` + `ChainL1Store`，`Kernel.enterRepairMode()`（单向）后 `new BlockchainImpl(kernel)`（构造器里的检查只记录）；钱包只用于构造 `Kernel`，不签任何东西。
- 步骤：重新扫描 → 若统计之上有主块先 `reconcileTipTo`（把 `nmain`/top 抬到它，否则回滚看不见它）→ 对窗口内每个无 ref 的 `BI_MAIN` 块 `updateBlockRef(M, self)` → `repairUnwindTo(target)`（`unWindMain` + 核验 `nmain == target`）→ 写标记 → re-check。目标 `target = max(0, min(LAST_COMPLETED_MAIN, 最早卡死高度 − 1))`。半途 `unSetMain`：块仍 `BI_MAIN` → 恢复库里的 `info.fee` 后把那一次 `unSetMain` 跑完；已清 → UNREPAIRABLE。
- 回滚后**不**重新打 `BI_MAIN_CHAIN`（打了会悬在启动 top 之上，下一次分叉会把整条主链回滚到创世）；块仍在库里，但节点只有收到同行**真正新的**块才会重新确认被回滚的高度——孤立修复的节点停在 `target`。
- 测试：`ChainRepairToolTest`（12）+ `RepairChainCommandTest`（7）+ `XdagCliTest` 两例：未完成 `setMain`（在链接之后的**下一次** `mineMain` 里由 handler 抛异常制造——`checkNewMain` 确认的是上一次 `mineMain` 的主块）、人为置 null 的 ref、统计之上的主块、半途 unwind 两种、深目标/force、dry-run 不改库、修复后重新确认与"干净重放"逐字节相等。

**D. G9 / G10**

- G9（已实施）：`MakeSnapshotEndToEndTest` 在基座上跑真实 `makeSnapshot(false)`，三目录的内容按启动路径实际读取的方式核验（BLOCKS 灌进第二个节点后顶主块可按高度读到、ADDRESS 经 `AddressStoreImpl` 余额相等、CHAIN_L1 哈希等于 `stateHash()` 且第二个节点导入后相等）；`--makesnapshot` 不可启动时退出 1。
- G10（已实施，形态有变）：`ChainL1ReorgPropertyTest` + `ReorgScenario`：种子 1–8（默认跑 2 个，`-Dxdag.reorg.full=true` 跑全部，`-Dxdag.reorg.seeds` 追加），竞争分支在**相同高度**重放同一批付费块，断言 reorg 后 `CHAIN_L1.stateHash()` == 分叉前 == 新基座直接 apply，外加余额/nonce/金库与标志；失败消息带场景。它的余额比对找出并修掉了既有的 `unApplyBlock` 费用除数错误（SP0a 规格 §12.2 G11；不修既有存储，见 §14 R9）。

**任务量估计**：8–10 个 TDD 任务。

### 5.2 SP0b-2：锁外预验证流水线与批量落盘（**已实施，见 SP0b-2 规格与计划**——`2026-09-18-xdag-chain-sp0b2-ingest-pipeline-design.md` v2 是竣工版，本节保留原方案，与实现不一致处以该规格为准；**本切片自己的实测中位 7157 块/s，当时未到 10,000**。门禁由 §5.2.1 在 2026-11-07 关闭，中位 19687 块/s。当时的原因见该规格 §4.3 与 `docs/benchmarks/2026-09-19-l1-import-pipeline.md`）

目标：把 `tryToConnect` 锁内工作压缩到"存在性 + link 校验 + 难度 + DAG 插入 + 孤块池更新"，其余在锁外并行完成；`saveBlock` 的三次 RocksDB 写合成一个 `WriteBatch`。

**设计要点**

1. `PreValidator`（线程池，`chain.ingest.threads` 默认 = 核数）：输入原始 512B；输出 `PreValidated{block, hashLow, classified, sigOk, extStructureOk, chunkStructure?}`。做：解析（`new Block(new XdagBlock(bytes))`）、`Block.getHash`、`ChainBlockClassifier.classify`、分片链结构（只看本块：seq/dataLen/link 数）、签名验证（`canUseInput` 的纯计算部分抽成静态方法 `SignatureCheck.verify(block, pubkeys)`，结果按 `(hashLow) → boolean` 缓存 `verifiedBlocks`，LRU 64k）。
2. **保序**：按 `sender 地址`（有 INPUT 的块）或 `chainId`（CALL/DEPLOY 的目标）哈希到 `chain.ingest.chains` 条队列；同一队列串行进入锁；不同队列可乱序。链头/分片块按其付费块的队列归队（分片块先到时进入等待映射，付费块到达时一起提交）。
3. **锁内**：`tryToConnect(PreValidated)` 重载：跳过已在锁外完成的解析与验签（`canUseInput` 改为"若 `preValidated.sigOk` 已知则直接用"）。**签名验证依赖的公钥集合来自块本身或 `AddressStore`**：锁外验签只对"公钥在块内"的账户交易有效；依赖存储的路径仍在锁内做，SP0b-2 先覆盖前者（占比由 SP0b-1 基准给出）。
4. **批量落盘**：`BlockStoreImpl.saveBlock` 三次 put → 一个 `WriteBatch`（`KVSource.batchWrite` 已在 SP0a 加入）；`saveBlockInfo` 保持独立（它在 apply 期间反复调用）。
5. `SyncManager.validateAndAddNewBlock` 去掉重复解析，改为投递到 `IngestPipeline`；`XdagP2pHandler` 不变。
6. **P1 不变**：预验证只是把锁内计算提前，判定不变；任何预验证失败的块仍走原路径得到同一个 `ImportResult`（预验证只能"加速通过"，不能"提前拒绝"，拒绝逻辑仍在锁内以保证结果一致）。

**测试**：等价性——同一随机块序列经 `IngestPipeline` 与经旧 `tryToConnect` 得到相同的 `ImportResult` 序列、相同的 `BLOCK/INDEX/ADDRESS` 内容；并发正确性——多队列并发投递后 DAG 内容与串行一致；基准前后对比写入 `docs/benchmarks`。

**任务量估计**：8–12 个任务。风险：`canUseInput` 与 `AddressStore` 的耦合；`processExtraBlock` 的孤块池语义。

### 5.2.1 SP0b-2b：锁内"其余"的压缩（**已实施，2026-11-07**；数字在 `docs/benchmarks/2026-11-07-sp0b2b-import.md`）

SP0b-2 把验签与落盘都搬出了锁，导入吞吐从 SP0b-1 的基线抬到 **7157 块/s**，但仍是 10,000 的 71.6%。缺口不是线程不够：付费块的锁内提交合计占整轮的 78.1%，而提交严格串行，所以**单提交线程的硬上限约 9164 块/s**——加预验证线程、加队列都翻不过这道墙（池利用率只有约 9%）。剩下的时间全在锁内的"其余"那一坨（**≥ 84% 的锁内时间**，与 SP0b-1 时几乎没变）。

1. **先补测量，再动代码（硬性前置）**：给基准加 `phase.*` 子步骤行——至少"链接校验里的 `AddressStore` 读"、"孤块池增删（`deleteFromQueue` 对四个队列做 `contains` + `remove`，是线性扫描）"、"难度计算与 top / 统计更新"。现在没有任何一行能把这 ≥ 84% 再拆开，不补就是在没有基线的情况下改共识路径。
2. **头号嫌疑：`AddressStore` 读**。`WriteBehindFactory` 只包 INDEX / BLOCK / TIME / ORPHANIND，**ADDRESS 是故意不包的**（它由 apply 路径写，那条路径本来就直写），而读缓存又只加在 INDEX 上，于是每个付费块的两个地址链接都是没有任何缓存的 RocksDB 读。候选解法：给 ADDRESS 加一层节点本地读缓存（写在直写路径上同步更新），或把校验需要的字段随 `PreValidated` 在锁外取（**但这会踩 P1**：`AddressStore` 是共享可变状态，锁外读到的值可能在进锁前就变了，只能当"加速通过"的提示，不能当判定）。
3. **目标**：平均每单位的锁内提交 ≤ 100 µs（目前 139.7 µs），即"其余"再砍约 34%。达不到就意味着 10,000 块/s 需要**锁内并行**（按发送方分片的多把锁），那是另一个量级的改动，SP0b-2 §1.2 已把它排除在外。
4. 与 SP0b-3 的关系：孤块池那一项两边都会碰（SP0b-3 要把 `memOrphanPool` 换成 `ChainOrphanPool`），**谁先做谁负责把那部分的 `phase.*` 行留下来**。

规格与实测：`docs/superpowers/specs/2026-09-18-xdag-chain-sp0b2-ingest-pipeline-design.md` §4.3、`docs/benchmarks/2026-09-19-l1-import-pipeline.md`。

### 5.3 SP0b-3：孤块池分队列、配额、TTL 与导入期费率策略（**已实施**；设计 `2026-09-19-xdag-chain-sp0b3-orphan-pool-design.md`，不挖矿节点留分片块见 `2026-09-23-sp0b3-chunk-pooling-without-mining-design.md`，AFTER 见 `docs/benchmarks/2026-09-19-orphan-pool.md`。移除代价不再随池深线性上升。`removeWorst.d125` 变贵对得上 `mainRef` 播种变深：BEFORE 132、AFTER 256，d500 两边都是 256，见该文 §A7.6）

1. `ChainOrphanPool` 替代 `memOrphanPool` 的单一 `LinkedHashMap`：按类别分队列——账户交易 / 分片块 / 其它 link 块；分片块再按来源 peer IP 与付费块目标 chainId 二级配额（`chain.orphan.chunkPerPeer` 默认 5,000、`chain.orphan.chunkPerChain` 默认 20,000）；全局 `orphanPoolLimit` 100,000 替代 `MAX_ORPHAN_SIZE = 3750`（账户交易队列保留原上限语义）。
2. **TTL**：分片块进入池后 `chain.orphan.chunkTtlEpochs`（默认 2 个纪元 = 128 s）内未被付费块引用则淘汰；与年龄规则对齐（超过两个纪元的分片本来就不可能再被合法引用）。
3. **落盘时机**：分片块被付费块引用（付费块 `IMPORTED_*`）后才 `saveBlock`；未被引用的分片块只在内存池。这改变了现有"导入即落盘"的行为，仅对 CHUNK 类块生效，其它块不变。
4. **导入期费率策略**（节点本地、可关闭）：付费块进入锁前，用 `ChunkChain.countLenient` 对其链头计数（锁外，可能读孤块池），`headerFee < chunkFee × count` 则拒绝转发与导入（返回 `INVALID_BLOCK` 变体 `CHAIN_FEE_POLICY`，不落盘、不进 DAG）。因为是策略而非共识，两个节点可能对同一块有不同决定；这不影响 `CHAIN_L1`——被拒绝的块从未进入本节点的 DAG，本节点会因 `NO_PARENT`/缺块在主块到来时按需拉取（与快照节点的路径相同）。策略默认开启，`chain.ingest.feePolicy=false` 关闭。
5. `getOrphan` / `OrphanBlockStore` 的接口保持；主块打包只从账户交易队列取。

**测试**：垃圾分片洪泛下账户交易仍可导入；TTL 淘汰后被付费块引用 → `NO_PARENT` → 拉取路径；费率策略开/关下 DAG 内容一致性（被拒块最终经拉取进入）。

**任务量估计**：8–10 个任务。

---

## 6. SP1：链执行引擎

SP1 是最大的子项目，建议切为 **SP1-1 WASM 引擎与 ABI → SP1-2 状态与承诺 → SP1-3 输入流与执行循环 → SP1-4 日志/回滚/快照与软预执行 → SP1-5 确定性与基准**。SP1 全程不改共识路径（不注册 handler、不改 `CHAIN_L1` 写入），它只读 `CHAIN_L1` 与块存储。

### 6.1 SP1-1：`WasmEngine`、模块验证与插桩（**已实施，2026-11-07**；Chicory 1.7.5，`io.xdag.chain.exec.wasm`）

- 依赖：Chicory（版本在子项目计划时钉死；要求同时具备解释器与运行时编译两种模式）。执行器只依赖 `WasmEngine`。
- `ModuleValidator`：按总规格 §8.1 白名单校验（拒绝浮点、SIMD、原子、异常、多内存、引用类型、尾调用；恰一个导出 `memory` 且声明 `max ≤ maxMemoryPages`；导入只来自 `xdag`；导出 `init/call/recv/query`）。失败 → `INVALID_CODE`。
- `GasInstrumenter`（确定性协议函数）：基本块入口注入 `xdag.gas(cost)`；`memory.grow` 前按页计费；函数入口/出口维护栈计数，超 `maxStackHeight` trap；输出模块的 sha256 记入测试向量（`codeHash → instrumentedHash` 固定）。插桩后模块本地缓存，`codeHash` 仍为原始字节哈希。
- `HostAbi`：实现总规格 §8.3 全部 `xdag.*` 导入，费用表来自 `GasSchedule`（协议常量类，激活后不可改）。
- 测试：白名单每条一个反例；插桩输出对固定 wasm 向量的哈希钉死；gas 计数在解释器与编译模式一致；`-Xss` 无关性（深递归模块在两种模式下同一 trap 点）。

### 6.2 SP1-2：状态、承诺与见证（**已实施，2026-11-07**。可变映射是 `StateTree`，哈希函数仍是无状态的 `SparseMerkleTree`。`OutboxMap`、`WitnessRecorder`、`ChainExecStore` 已落地。快照页的存储键比下表多一个 `page u32`，因为一页装不下整个 seq。§8.3 不等式在 `StateAndWitnessTest`）

- `SparseMerkleTree`：256 层、SHA-256、空子树预计算；纯函数 `root/proof/verify`。`get/put/remove` 在 `StateTree`。`nonEmptySiblings(key)` 与 `nonEmptySiblings(proof)` 都是一等 API（见证计费用证明上的那个）。
- `Mmr`：append-only，`root/size/proof/verify`。
- `OutboxMap`：小 SMT，key = dstChain，value = `mmrRoot ‖ size`。
- `WitnessRecorder`：记录一次调用的读集（key, value|absent, 证明）、写集（key, 兄弟路径）、累计 `witnessBytes`；提供 `estimateFromGas(gasUsed)` 上界。
- `ChainExecStore`（RocksDB 列 `CHAIN_EXEC`，节点本地）：前缀表——`0x01 chainId‖key → value`、`0x02 chainId → 最新 seq/根`、`0x03 chainId‖seq → 变更集`、`0x04 chainId‖seq‖page u32 → 快照页`、`0x05 chainId‖dst → MMR 节点`、`0x06 chainId‖seq‖k → C_k 开解`、`0x07 chainId‖blockHash → 回执`。
- 属性测试：随机调用的实际 `witnessBytes ≤ estimateFromGas(gasUsed)`（§8.3 不等式）；SMT/MMR 证明正反例；同一 KV 序列在两种插入顺序下根相同。

### 6.3 SP1-3：输入流与执行循环（**已实施，2026-11-07**。嵌套帧是 `ExecWorld.Layer`，不另有 `CallFrame` 类。重入标记是原始 wasm 的 custom section `xdag.reentrant`（选择子 u32 小端），插桩会丢掉 custom section。`onUnsetMain` 的回滚在 SP1-4）

- `InputStreamBuilder.inputs(chain, h)`：`systemInputs`（本高度成为规范的锚定 → 奖励输入；SP3 之前为空）++ `deliveredMessages`（本高度可交付的段展开；SP4 之前为空）++ `confirmedBlocks`（`CHAIN_L1` 0x0C 按 `0..callCount−1` 枚举，只取 `status == OK` 的 CALL/DEPLOY，`INVALID_*` 输入仍占位并产生 `status` 回执）。
- `ChainExecutor.step(chain, h)`：逐输入执行总规格 §7.2 的事务语义（预扣 gas、执行、提交/回滚、退还、承诺 `C_k`）；DEPLOY 输入执行 `init`；`INSUFFICIENT_GAS/FAILED/INVALID_*` 都产生承诺与回执。
- `CallFrame` 嵌套 updater：深度 ≤ `maxCallDepth`，默认禁重入（导出元数据 `reentrant` 标记放行）。
- `ChainLedger`：系统合约 `0x00…00` 的 KV：`bal[addr]`、费用池、出站在途。
- 与 L1 的同步：执行者监听 `onSetMainEnd(h)`（节点本地事件总线，非共识钩子）推进各订阅链到 seq = h；落后时批量追赶。
- 测试：固定输入流向量的根与承诺钉死；`INVALID_*` 输入退款路径；重入拒绝；深度上限。

### 6.4 SP1-4：变更日志、回滚、快照与软预执行（**已实施，2026-11-08**）

变更集保留最近 128 个 seq。`seq % 64 == 0` 把执行库里的 KV 写成 `0x04` 快照页。读一个已经滑出窗口的 seq 时，从该 seq 的快照页装进副本，装出来的状态根等于当时的 `stateRoot`。`onUnsetMain(h)` 把 `appliedSeq >= h` 的订阅链 `rewindTo(h-1)`；变更集不够才把驱动停住。`ChainExecutor.setPending` 在分叉出来的 runtime 上跑调用，不 `flush`。`pending` 余额、状态、证明、query 和 `estimateGas` 走这份副本。生产路径用 `PendingCalls.dfs`：从当前 top 起，按 `applyBlock` 的后序（先 link，再块本身），停在已经是主块或已应用的块上。不在这条候选链上的孤块不进 pending。

- 每 seq 变更集（旧值/新值 + outbox/账本增量），保留 `K = 128`；`rollbackTo(seq)`；每 `snapshotInterval = 64` 落全量 KV 快照页 + 根。
- 回滚触发：`onUnwind(h0)`（L1 事件）→ 所有订阅链回滚到 ≤ h0；源锚定否决（SP3）→ 回滚到消费该段之前。
- 软预执行：对未确认 CALL 按临时 DFS 序在影子 updater 上执行，只服务 `pending` 视图；永不写 `CHAIN_EXEC` 主状态。
- 测试：随机 apply/unwind/replay 的 N2 属性；快照页重建根一致。

### 6.5 SP1-5：确定性与基准（**已实施，2026-11-08**）

同一输入在解释器和编译模式上得到同一个状态根和承诺（`TwoModeTest`，钉仍是 gas 3754 / `0x781f0ce1…` / `0xbbfc95f2…`）。编译器抛 `RuntimeException`（含 JVM 方法上限）时模块退回解释器，`PreparedModule.fellBack()` 为真，根不变。节点的 `ChainExecutor` 用 `ChicoryEngine.compiler()`。`E2Replay` 仍强制解释器。

`ExecBenchTest`：4000 笔 `transfer_from_caller(1)`，三轮中位解释器 14814 调用/s、编译 15376 调用/s，都过 2000。SHA-256 一次 32 字节 161 ns，256 次 9208 ns，大约是一笔编译转账的 14%。E10 定死继续用 SHA-256。`GasSchedule.V1` 不改，操作码费用不是这 65 µs 的大头。数字在 `docs/benchmarks/2026-11-08-sp1-5-exec.md`。

- 两模式一致性：同一输入流在解释器与编译模式得到相同根与承诺（若 Chicory 编译模式对某模块退回解释器，需在结果中可观测但根不变）。
- gas 微基准校准费用表，写入 `docs/benchmarks`；决定 blake3 是否替换 SHA-256（E10，激活前定死）。
- 单链执行吞吐基准（简单转账合约）。

**SP1 任务量估计**：25–30 个任务，建议拆成两份计划（SP1-1/2 与 SP1-3/4/5）。

### 6.6 SP1 对后续子项目暴露的接口

`ChainExecutor.stateRootAt(chain, seq)`、`commitmentsBetween(chain, prevSeq, seq)`、`outboxMapRootAt`、`proofFor(chain, seq, kind, key)`、`receipt(blockHash)`、`query(chain, contract, selector, args, view)`。

### 6.7 共识相关注意

SP1 本身不写共识，但 **仲裁（SP3）要复用 SP1 的解释器执行与见证格式**：`WasmEngine.isInterpreterMode()` 必须能被 SP3 强制；`WitnessBackedStore`（用见证代替真实存储）必须与 `ChainStateStore` 同接口。SP1 在设计 `ChainStateStore` 时就要让"读未证明的 key"能表达为 trap。

---

## 7. SP2：资产流与守恒（2026-11-07 完成。M4 仍未关：没有 SP3 的锚定写入、挑战和罚没）

SP2 引入第一批 **共识 handler**（`ClaimHandler`）与第一处 **系统划账**（硬分叉点 (a)）。激活前处理器不派发 handler（`ctx == null` 直接返回），CLAIM 块仍是普通自转。

落盘的类：`io.xdag.chain.l1.handlers.ClaimHandler`；`io.xdag.chain.asset` 下 `VaultLedger`、`WithdrawOutbox`、`OutboxEntry`、`ClaimVerifier`、`ClaimProof`、`AnchorRecord`、`Settlement`、`SettlementJournal`。`ChainExecutor` 的出箱体改走 `WithdrawOutbox.send`，字节布局与 SP1-3 相同（`ChainExecutorTest` 的根和承诺没变）。

0x06 值（SP3 写，SP2 只读）：`status u8 ‖ anchorHash 32 ‖ outboxMapRoot 32`。status：`CANONICAL 1`、`FINAL 2`、`VOIDED 3`、`IGNORED 4`。CLAIM 只认 `FINAL`，且 `anchorHash` 必须等于 `ClaimExt.anchor`（link[0] 经 `Address.parse` 后的 32 字节，前 8 字节为 0）。键：`0x06 ‖ chainId(20) ‖ seq u64 LE`。

0x08 键：`src(20) ‖ dst(20) ‖ index u64 LE`，值是认领块的 `block.getHash()`。L1 提现的 dst 是 20 个 0。跨链（flag bit0）的 dst 是目标链。两条 MMR 不会撞键。

0x10 键：`blockHash(32)`，值 `from20 ‖ to20 ‖ amount u64 LE ‖ src20 ‖ dst20 ‖ index u64 LE`。进状态哈希。

证明链载荷版本 1（`ClaimProof`）：`version u8 ‖ dst 20 ‖ present u8 ‖ valueLen u32 LE ‖ value(40) ‖ sibling[256] ‖ Mmr.Proof ‖ entryLen u32 LE ‖ entry`。value 是 outbox 叶：`mmrRoot ‖ size u64 BE`。校验失败、金库不够、锚定缺失或未终局都不写 0x08 / 0x10，index 留着下次再认。金额高位为 1（≥ 2^63 nano）直接拒绝，`XAmount` 是有符号 nano，总供应量放得下。

`chainTransfer` 只在链钩子栈上划账。余额搬动发生在 CHAIN_L1 批次提交之前，崩溃窗口与 `applyBlock` 其余部分相同。`onUnapplied` 只反向 journal 里记过的那一笔；没应用过的块是空操作。

### 7.1 组件

| 组件 | 层 | 内容 |
|------|----|------|
| `VaultLedger` | 执行侧 | 链内账本视图 + 出站在途/入站在途统计，供 I1 校验与 RPC |
| `WithdrawOutbox` | 执行侧 | `withdraw(addr, amount)` → outbox(L1) 条目；`send(value)` → outbox(dst) 条目；MMR 追加 |
| `ClaimVerifier` | 共识 | 校验 CLAIM：终局锚定存在（0x06 状态 final）、`index` 未认领（0x08）、`amount/recipient` 与 MMR 叶一致、MMR 成员证明 + outboxMap SMT 证明对 `outboxMapRoot` 成立 |
| `ClaimHandler` | 共识 handler | 通过 → 写 0x08、系统划账 `金库(srcChain) → recipient`（flags.bit0 时 recipient 是目标金库）；`onUnapplied` 按 0x08 记录逆操作 |
| `SettlementJournal` | 共识 | `CHAIN_L1` 前缀 `0x10 blockHash → 划账明细`（进状态哈希）：每次系统划账记账，unwind 时精确反向（借鉴 dev-evm 的 journal 经验：只反向"确实做过的"） |

### 7.2 系统划账与 `AddressStore`

- 划账通过 `BlockchainImpl.chainTransfer(from20, to20, amount, journalKey)`。它不走 `subtractAmount`：那个方法把余额不足吞掉仍然返回，配对贷记会凭空造币。`Settlement.move` 先检查再写两侧。金库不足或金额高位为 1 → 不写 0x08、不划账（fail-safe，不把 index 烧掉）。
- 反向：`onUnapplied` 读 journal 做逆向划账，然后删 journal 与 0x08。
- 硬分叉：激活前 CLAIM 块只是普通自转块；激活后才有划账。

### 7.3 测试

- 不变量 I1–I3 随机操作序列（存入/执行/withdraw/send/CLAIM/reorg）；重复 CLAIM 拒绝；错误证明拒绝；unwind 后金库与用户余额精确恢复；快照节点与全量节点对同一 CLAIM 判定一致。

**任务量估计**：10–12 个任务。

---

## 8. SP3：认证者、锚定、终局与欺诈证明（2026-11-08 完成。M4 关上）

保证金、规范链、终局、E1/E2/E3、罚没、提现窗、奖励输入、可交付标记、消息体、`onSourceVoided`、`AnchorPublisher` 和 `Challenger` 已落地（`AnchorFlowTest`、`E2FlowTest`、`MessageFlowTest`、`E2ArbitrationBenchTest`）。切片计划仍是 **SP3-1 → SP3-4**，下面四节是原计划；和代码不一致的地方以本节为准。

- 0x06 值是 205 字节：前 65 字节是 SP2 的 `AnchorRecord`，CLAIM 只读这段。尾是 `stateRoot ‖ prevSeq ‖ inputCount ‖ segmentCount ‖ confirmHeight ‖ parent ‖ attester ‖ commitmentHead`。
- 同 seq 的败者不写短键。长键是 `0x06 ‖ chain ‖ seq ‖ anchorHash`，撤销只删这一条。
- `confirmHeight` 是锚定块所在主高度，终局触发在 `confirmHeight + W`（默认 32）。`onSetMainEnd` 先裁挑战（每高度 4 个，多的顺延），再把仍是 `CANONICAL` 的锚定改成 `FINAL`，再付到期解绑，然后写 `DELIVER` 标记。`D == W` 时只有 `FINAL` 可交付、可消费。撤销删掉本高度写下的标记。
- `inputCount = Σ callCount + Σ (to-from) + Σ 奖励`。奖励是 `confirmHeight` 落在 `(prevSeq, seq]` 的规范或终局锚定，含本锚定自己。`inputHash = sha256("reward" ‖ anchorHash)`。执行器把当时的费用池划给认证者。不另写 0x0C，也不增加 `callCount`。
- E2 用 `ChicoryEngine.interpreter()` 重执行见证里的那次调用。前态行重建不出 `R_prev`、见证畸形、或重执行陷阱，都判失败：押金给认证者，不罚没。`C' != C_k` 才罚没并否决。不是调用槽的 E1/E2 退押金。单字节 `Witness.e2()` 解码失败，走失败而不是退押金。
- `BlockchainImpl.precomputeChallenge` 在 `tryToConnect` 进锁之前调用 `HeightTriggers.preview`。`SyncManager.importBlock` 和 `importPreValidated` 同样先预计算。锚定还不是规范、见证拼不起来，就不写缓存，`fire` 再算。
- `AnchorPublisher.publish` 用调用方给的承诺列表和 `DueSegments` 组 ANCHOR，不负责导入。`Challenger.diverge` 找第一处分歧，`Challenger.file` 组 CHALLENGE。
- 罚没打的是该链保证金，这条为 0 才打全局保证金。一半给挑战者，余数进 `sha256("xdag-chain-burn")[0..20]`，奇数 nano 归销毁。挑战押金另退。否决从链头往回把被挑战锚定和它的规范后代改成 `VOIDED`，链头回到父锚定。
- 提现窗在 `WithdrawWindow`，不在 `ClaimVerifier.verify`。`f` 是本链全部保证金加上全部全局保证金。窗口按 CLAIM 的确认高度向下对齐到 W。没有链头就拒绝。`ClaimHandler` 必须传入 `WithdrawWindow`。生产路径用 `WithdrawWindow.of`。`ClaimFlowTest` 显式传 `WithdrawWindow.unlimited()`。
- 高度 `h` 的输入是奖励、然后 `confirmHeight + D == h` 的出箱条目、然后调用。条目在源链 `CHAIN_EXEC` 的 MMR 里，叶子是 `sha256(entry)`。交付先把 `value` 记给原发送者，再跑 `recv`；`recv` 失败只回滚帧，钱留在发送者。源链还没执行到该 seq 时 `ready` 为假，驱动先跑源链。没有条目就不编造。
- 每个 seq 写一条 `ExecChangeSet`（状态前像、出箱旧长度、opening 和回执）。`HeightTriggers` 在否决提交之后调 `ChainExecDriver.onSourceVoided`：消费链的 `appliedSeq` 已经到达 `confirmHeight + D` 就滚回到该高度之前。本链自己的执行不滚。`D == W` 不滚。L1 把 `srcSeq` 不小于被否决 seq 的 0x0B 游标退到仍活着的段的 `from`，没有这样的段就删掉游标。`onUnsetMain` 仍然只停住。
- `E2ArbitrationBenchTest` 用解释器重执行一笔 `gasLimit = maxCallGas`（10_000_000）的 `loop/br`，gas 打满上限。断言的是 `E2Replay.replay` 本身 < 2 s。整段测试 0.985 s，含未计时的第一次执行。承诺一致时裁决是失败（押金给认证者）。

SP3 引入 `BondHandler / AnchorHandler / ChallengeHandler` 与高度触发器，是共识复杂度最高的子项目。切片：**SP3-1 保证金与锚定规范链 → SP3-2 承诺链与终局/触发器 → SP3-3 见证与仲裁 → SP3-4 罚没、级联回滚与认证者/挑战者进程**。

### 8.1 SP3-1：BOND/UNBOND 与锚定规范链

- `BondHandler`：BOND → 0x04 `attester‖chainId` 增额（OUTPUT 到 `CHAIN_BOND_VAULT`）；UNBOND → 记申请高度并向 0x09 高度触发器登记 `h + W`。反向对称。
- `AnchorHandler.onApplied`：总规格 §9.3 六项有效性检查（全部是 `CHAIN_L1` 点查 + `BLOCK_HEIGHT` 索引 + 分片链 `totalLen`），通过 → 0x06 锚定记录 `canonical`、0x05 链头前进、0x09 登记 `h + W` 终局触发；同 seq 后来者忽略（写一条 `ignored` 记录便于 RPC 解释）。反向：删记录、链头回退。
- 承诺链在 SP3-1 只校验长度与结构，不解析承诺内容。

### 8.2 SP3-2：承诺链、终局与高度触发器

- `CommitmentChain`：承诺链编解码（已消费段列表 + `C_1..C_n`）；`AnchorPublisher`（执行侧）从 SP1 的 `commitmentsBetween` 与 `InputStreamBuilder` 的段消费结果构造并签发 ANCHOR 块（含自转 MIN_GAS 付费）。
- `HeightTriggers`：`onSetMainEnd(h)` 固定顺序处理 0x09 的到期项：① 本高度确认的 CHALLENGE 仲裁应用 ② 锚定终局（`canonical → final`）③ UNBOND 归还（系统划账，走 §7.2 的 journal）④ 段可交付标记 ⑤ 锚定奖励系统输入（写入 0x0C 作为 `kind = SYSTEM` 输入，供 SP1 的 `systemInputs`）。`onUnsetMain` 逆序反向。
- 段游标 0x0B：消费段列表通过校验后推进 `to`；反向回退。

### 8.3 SP3-3：见证与仲裁

- `WitnessCodec`：`WitnessV1` 分片链载荷编解码（E1/E2/E3），总长 ≤ `maxWitnessBytes`。
- `Arbiter.verify`：总规格 §10.3 算法；E2 用 `WasmEngine`（强制解释器）+ `WitnessBackedStore`（读集来自见证，未证明读 → trap → 挑战失败）。纯函数：只读 `CHAIN_L1` 已确认状态 + 代码库 0x03 + 见证。
- `VerdictCache`：`tryToConnect` 导入 CHALLENGE 时（锁外线程池）预计算裁决；`ChallengeHandler.onApplied` 优先取缓存，缺失才锁内重算；每高度最多 `maxChallengesPerHeight = 4`，超出的进 0x09 顺延队列（确定性，按 DFS 序）。测试锁死"缓存 == 重算"。
- 仲裁结果 0x0A；成功 → 锚定及后代 `voided`、链头回退到父、罚没（§8.4）；失败 → 押金没收给认证者（journal 划账）。

### 8.4 SP3-4：罚没、级联回滚与进程

已落地的回滚是上面那条：`onSourceVoided` 用 `ExecChangeSet`，不是 K=128 的完整变更日志。下面是原计划。

- 罚没：50% → 挑战者、50% 销毁（`CHAIN_BOND_VAULT` → 挑战者地址 + 销毁地址；journal 记录）。
- 级联：被否决锚定的段被谁消费过（0x0B 游标历史）→ 那些链的执行者收到 `onSourceVoided(srcChain, seq)` 事件回滚到消费前（执行侧）；L1 侧只改锚定状态与游标。
- `Challenger`（执行侧进程）：对本地订阅链的每个新规范锚定比对本地承诺，发现分歧即构造见证并签发 CHALLENGE。
- `maxWithdrawPerWindow`：SP3 定公式并实现在 `ClaimVerifier`（每链每 W 窗口累计提现 ≤ f(总保证金)）。

### 8.5 测试

- 对抗：E1/E2/E3 各类错误锚定必被挑战成功；正确锚定的挑战必失败且押金没收；见证超长/未证明读/篡改承诺开解全部判失败；`maxChallengesPerHeight` 顺延确定性。
- 有界性：`maxCallGas` 上限的 E2 仲裁耗时基准 ≤ 2 s。`E2ArbitrationBenchTest` 已过，见本节开头。
- N2：BOND/ANCHOR/CHALLENGE/CLAIM 混合序列的随机 reorg 属性。
- 两类节点等价：快照节点对同一 CHALLENGE 裁决一致（代码库随快照）。

**任务量估计**：25–30 个任务（两份计划）。

---

## 9. SP4：订阅与 P2P（2026-11-09：执行器只跑订阅链。段证明、快照引导、自发 `0x1E` 已接到执行器。`ThreeNodeDrillTest` 覆盖 D=0、D=W 和罚没。`sh docker/up.sh` 退出 0，三个池在 8001 上互连）

### 9.1 订阅集合与过渡模式

- `ChainSubscriptions`：配置 `chain.subscribe = [chainId...]` 与 `chain.subscribeAll = true|false`（D6，v1 默认 testnet 上 `true`）；执行者只对订阅链跑 SP1 引擎；未订阅链只保留 `CHAIN_L1` 锚定索引。
- 握手后互发 `0x1B CHAIN_SUBSCRIPTIONS`（路由提示，不影响 gossip）。

### 9.2 消息（码点 0x1B–0x1F，已核实 0x10–0x1A 在用、0x1B 起空闲）

| 码 | 名称 | 内容 | 服务方 |
|----|------|------|--------|
| 0x1B | CHAIN_SUBSCRIPTIONS | chainId 列表 | 所有节点 |
| 0x1C/0x1D | CHAIN_SNAPSHOT_REQUEST/REPLY | (chain, seq, page) → KV 页 + 页哈希 | 订阅者 |
| 0x1E/0x1F | CHAIN_PROOF_REQUEST/REPLY | (chain, seq, kind, key) → 段内容 + MMR 证明 / outboxMap SMT 证明 / C_k 开解 / 事件 | 订阅者 |

- 新订阅者引导：最近 final 锚定 → 拉快照页 → 校验根 == 锚定 `stateRoot` → 从该 seq 之后重放；无锚定，或对端没有快照，从创建高度重放。落地：`ChainExecDriver` 在 `appliedSeq < 0` 时找本链最新 FINAL，`ChainPull.snapshot` 发 `0x1C`，`SnapshotSync.gather` 收页。页里是执行库存的状态字节，装回去之后 `ExecWorld` 的根必须等于锚定 `stateRoot`，对不上就删掉这次写入。回复还没到则这一轮停住。执行过的 seq 由 `ChainExecutor.publish` 写进 `ChainRecords`，空库不再是唯一答案。
- 跨链交付：目标链执行者在 `h_deliver` 前通过 0x1E 拉取源段内容与证明；拉不到 → 该链执行停在该高度（活性，不影响共识），并持续重试。落地：握手后 `XdagP2pHandler` 把连接交给 `ChainPull.wire`，由它发出 `0x1E` 并用同一个 request id 取 `0x1F`。`WireProofs` 先要 outboxMap 证明，再按本地已有 MMR 长度要段。`SegmentIntake` 要求段的 MMR 根等于该锚定 outboxMap 里这个目的链的值，`from` 前面有缺口则 HOLD，根对不上则 REJECT 且不写。通过后写 MMR 和两个出箱长度，不写源链 head。`setProofs` 仍可直接塞证明，设了就不再发请求。没连上对端、也没设 proofs 时，仍要等本地把源链执行完。

### 9.3 多节点 devnet

- 3 节点 compose 在 `docker/`，项目名 `xdagj-devnet`，复用 devnet 的非共识项。pool-a 只订 `…0001`，pool-b 只订 `…0002`，pool-c `chain.subscribeAll = true`。这三份 id 是 conf 字面量，不是 `chainIdOf` 算出来的链。2026-11-09 `sh docker/up.sh` 退出 0：三个容器对上过端口 8001（ESTABLISHED，连接在 `/proc/net/tcp6`），之后已停。进程内演练仍是 `ThreeNodeDrillTest`：A 发布源链段证明；B（D=0）自己发 `0x1E`，`recv` 入账 50；C（D=W）在高度 4 余额仍是 0，锚定改成 FINAL 后在高度 5 入账。同一条测试调用 `AnchorFlowTest.slashBadCall`：E1 对不上就把保证金劈成挑战者和销毁地址，锚定 VOIDED。已决：不拉起 `xdagj-devnet`。有 `chain create` 块之前算不出 `chainIdOf`，conf 继续用字面量。D=0、D=W、罚没以 `ThreeNodeDrillTest` 和 `AnchorFlowTest.slashBadCall` 为准。`D == W` 不回滚，`ChainExecDriver` 已说明原因。`ThreeNodeDevnetTest` 仍覆盖订阅分裂和拉页。新订阅者从 FINAL 快照恢复状态，不重放那一截，也在 `ThreeNodeDrillTest`。

**任务量估计**：15–18 个任务。

---

## 10. SP5：开发者面

- `chain_*` RPC（总规格 §16.1 全部方法）：实现层复用 SP1 的 `ChainExecutor` 视图接口；四级视图 `pending/confirmed/anchored/final` 由执行者状态 + `CHAIN_L1` 锚定索引合成；`chain_sendCall` 接受原始块与分片链，投递到 SP0b 的 `IngestPipeline`；激活前一律拒绝（E5）。
- ABI 附录：参数编码（borsh 风格紧凑编码）、selector 规则、事件编码、错误码表。
- Rust SDK `xdag-contract`（宏、存储集合、消息类型、内存宿主）；客户端库 `xdag-client`（TS + Rust）；CLI `xdag chain …`（复用 `Commands`/`Shell` 框架）。
- 参考 DApp：XRC-20；单链 DEX；跨链消息演示。
- 文档：开发者指南、运维指南（快照三目录、修复命令、订阅配置）、ABI 附录。

**已落地**：`anchored` / `final` 用变更集在副本上回到锚定 seq，不改活状态。`queryAt` 在合约行的 `deployHeight > seq` 时返回 null，不拿后来部署的代码去跑更早的 seq。执行器写的回执是 `status ‖ gas ‖ commitment ‖ return ‖ seq ‖ events`。旧回执没有尾部时 seq 为 −1，确认级 `confirmed`。新回执的确认级：FINAL 锚定覆盖该 seq 为 `final`，非 VOIDED 锚定覆盖为 `anchored`，否则 `confirmed`。`chain_buildClaim` 用该 seq 的出箱前缀拼 `ClaimProof`。`/chain` 上文本帧 `receipts|events|anchors` 订阅推送；锚定推送来自 `ChainL1Store.commit`。`AbiCodec`：小端 `u32`/`u64`，`bytes` 为长度前缀，selector 为 `sha256(签名)[0..4]`，事件为 `sha256(签名) ‖ body`。telnet `chain` 读 `balance|state|query|head|anchor|receipt|claim|send|subscribe`。`ChainCli.Signer` 用钱包第一个账户签名 `call|create|deploy|bond|unbond|challenge`，以及参数多于读形式的 `anchor`（11 个）和 `claim`（8 个）；块和分片交给 `submitBlock`。nonce 是 `getTxQuantity + 1`。

**还没有**：已决，合约地址不可覆盖。`contractIdOf` 是 `sha256("xdag-contract" ‖ 部署块哈希)[0..20]`。每笔 DEPLOY 都是新地址，`applyDeploy` 的 `putContract` 不改写另一笔部署的行。`queryAt` 在 `deployHeight > seq` 时返回 null，表示那时还没有这份合约；之后跑的是这一行指向的代码。不加 `0x11`。`#[xdag::contract]` / `#[xdag::method]` 给内存宿主生成 `call` 和 `reentrant_selectors`。`Map` / `VecStore` / `Set` 在同一宿主。`wasm::token` / `pool` / `inbox` 是旧夹具，selector 0，不是链上 ABI，钉在 `src/test/resources/chain-sdk/`。`ReferenceDappsTest` 跑这三份：转账后余额 30/20，兑换后储备 125/80，`send` 改写出箱根。`SdkDeployTest` 用 `chain deploy` 组块，`ChunkChain.assemble` 拼回原字节后再跑。行内 CALL、超过 256 字节的 CALL 分片链，以及 DEPLOY、ANCHOR、CLAIM、CHALLENGE 由 Rust 和 TypeScript 组出，与 `ChainBlockBuilder` 一致（`ClientCallSignTest`、`ClientExtSignTest`）。`tools/xdag-wasm` 用 rustc 编出 token、pool、inbox，钉在 `src/test/resources/chain-sdk/rust/`。`RustWasmTest` 在编译器上跑 mint、transfer、balanceOf、Transfer、swap、ping，并把 token 经 `chain deploy` 拼回原字节。客户端源是 `tools/xdag-client/abi.ts`，`abi.js` 是 `tsc` 的输出，测试导入它。

**任务量估计**：20–25 个任务（SDK/客户端库为独立仓库或 `tools/` 子目录）。

---

## 11. 跨子项目的统一设计

### 11.1 存储总表

| 库 | 层 | 进快照哈希 | 内容 |
|----|----|-----------|------|
| `CHAIN_L1` | 共识 | 是（0xFE/0xFF 除外） | 0x01–0x0E（SP0a）、0x10 划账 journal（SP2）、0x04/0x05/0x06/0x08/0x09/0x0A/0x0B 由 SP2/SP3 启用 |
| `CHAIN_EXEC` | 节点本地 | 否 | 链 KV、变更集、快照页、MMR、承诺开解、回执 |
| `BLOCK/INDEX/ADDRESS` | 共识 | 现有 | 不新增语义；系统划账只经 `chainTransfer` 入口 |

`CHAIN_L1` 新前缀由本文预留：`0x10 SETTLEMENT_JOURNAL`、`0xFE LOCAL_META`（节点本地、不进哈希；SP0b-1 最终把完成标记放在 `BlockStore`，此前缀暂未使用，保留给将来的节点本地元数据）。

### 11.2 配置与参数

- 共识参数只从 `ChainSpec` 读，默认值全网一致，共享网络不设置；新增共识参数（`W`、`minBond`、`gasPerWitnessByte`…）随子项目加入 `ChainSpec` 并沿用"启动校验 + 覆盖告警"模式。
- 节点本地参数（`chain.ingest.*`、`chain.orphan.*`、`chain.consistency.window`、`chain.subscribe*`）允许 conf 设置，仍不写进仓库 conf 文件。

### 11.3 激活与硬分叉流程

1. testnet：`chain.activation.height` 由治理定为未来高度 H；所有节点升级到含 SP0–SP5 的版本；H 前 `ChainActivation` 门控钱包/RPC。
2. 快照发布者在 H 前后各发布一次三目录快照。
3. 观察期（建议 ≥ 4 周）：一致性检查零命中、随机 reorg 属性测试在真实数据上抽样运行、至少一次演练挑战。
4. 主网重复上述流程。`ActivationObservation.fromReport` 用 `ChainConsistencyCheck` 的 stuck 数当命中，把 1–3 收成一个谓词：`chain activation watch` 在未来高度、两份哈希不同的快照、零命中、一次挑战和 28 天都齐时回答 `ready`，否则 `open`。`chain activation mainnet` 只在 `ready` 且提议高度是另一个未来高度时回答 `allowed`。它不调用 `setChainActivationHeight`，也不往 conf 里写 `chain.activation.height`。

### 11.4 快照

三目录已定；后续子项目新增的 `CHAIN_L1` 前缀自动进入导出/哈希；`CHAIN_EXEC` 不进快照（可重放）。

---

## 12. 测试与验证策略总表

| 类别 | SP0b | SP1 | SP2 | SP3 | SP4 | SP5 |
|------|------|-----|-----|-----|-----|-----|
| TDD 单元 | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ |
| 属性（N2 随机 reorg） | G10 建立框架 | 执行状态 | 资产流 | 锚定/挑战混合 | — | — |
| 属性（N4 守恒 I1–I3） | — | 账本 | ✓ | 罚没/押金 | — | — |
| 确定性（N1） | 等价性（流水线 vs 旧路径） | 两模式一致；插桩钉死 | 快照 vs 全量节点 | 缓存 == 重算 | — | — |
| 对抗 | 分片洪泛 | 恶意模块 | 错误证明/重复 CLAIM | E1/E2/E3、超长见证 | 拉取拒绝服务 | 激活前拒绝 |
| 基准 | 导入块/s 前后 | gas 校准、执行吞吐、SMT | — | 仲裁耗时上限 | 引导时间 | — |
| 端到端 | 修复命令、makeSnapshot | — | — | — | 3 节点 devnet | DApp 演示 |

每个子项目的计划必须在"最后一个任务"包含：`mvn license:check`、全量 `mvn test`、规格同步、`.claude/docs` 本地文档、记忆更新。

---

## 13. 里程碑、依赖与门禁

### 13.1 依赖图

```
SP0a ✅ ─┬─► SP0b-1 ✅ ─► SP0b-2 ✅ ─► SP0b-2b ✅ ─► SP0b-3 ✅
         │
         └─► SP1-1 ✅ ─► SP1-2 ✅ ─► SP1-3 ✅ ─► SP1-4 ✅ ─► SP1-5 ✅
                                          │
                                          ├─► SP2 ✅ ─┐
                                          └─► SP3 ✅ ─┤
                                                   ├─► SP4（线格式/页/证明/段装入）─► SP5（chain_* RPC）
SP0b-3 ✅ ─────────────────────────────────────────┘
```

SP0b 与 SP1 并行（不同包、不同人/会话）；SP2 与 SP3 并行（都依赖 SP1-3）。SP4 的订阅、消息、页、证明校验，以及把验过的段装进目的链出箱，已经做了。已决不拉起 `xdagj-devnet`。D=0 / D=W 和挑战罚没以 `ThreeNodeDrillTest` 和 `AnchorFlowTest.slashBadCall` 为准。

**SP0b-2b（§5.2.1）插在 SP0b-2 与 SP0b-3 之间，并且已经做完**：SP0b-2 自己的验收（导入 ≥ 10k 块/s）当时未达成，缺口在锁内"其余"；SP0b-2b 把锁内均值压到 42–49 µs，中位 19687 块/s，门禁关闭。它与 SP0b-3 在孤块池上有重叠，顺序可换。SP0b-3 也已经做完。已决不拉起 `xdagj-devnet`。2026-11-09 对上过 8001 之后已停。D=0 / D=W / 罚没以进程内测试为准。

### 13.2 里程碑

| 里程碑 | 状态 | 内容 | 出口门禁 |
|--------|------|------|---------|
| **M1 基线** | 完成 | SP0b-1 完成 | 基线文档；G1/G2/G9/G10 关闭；全量绿 |
| **M2 引擎** | 完成 | SP1-1/2 完成 | 白名单/插桩测试向量已钉死。§8.3 不等式：随机读写的 `witnessBytes` ≤ `estimateFromGas(gasUsed)`（`StateAndWitnessTest`） |
| **M3 执行** | 完成 | SP0b-2/2b 导入门禁；SP1-3、SP1-4、SP1-5 | 单链执行：解释器中位 **14814** 调用/s，编译中位 **15376** 调用/s（4000 笔转账，三轮）。两模式同根同承诺。**导入 ≥ 10k 块/s 已达成**：20000 块负载 `pipeline` 中位 **19687 块/s**。见 `docs/benchmarks/2026-11-08-sp1-5-exec.md` 与 `docs/benchmarks/2026-11-07-sp0b2b-import.md` |
| **M4 经济与安全** | 完成 | SP2、SP3 | `ClaimFlowTest` 覆盖 I1/I2。`AnchorFlowTest` 覆盖保证金、终局、E1、E3、顺延、畸形 E2、可交付标记、缓存、发布、挑战组块和否决后退游标。`E2FlowTest` 覆盖解释器重执行。`MessageFlowTest` 覆盖 `recv` 和 `onSourceVoided`。`E2ArbitrationBenchTest` 覆盖 2 秒上限。docker 罚没不在本里程碑 |
| **M5 网络** | 完成 | SP0b-3 完成；SP4 的线格式、页、证明、段装入、快照引导、自发 `0x1E` 完成；`docker/up.sh` 拉起三个池 | 已决：不拉起 `xdagj-devnet`。2026-11-09 对上过 8001 之后已停。D=0、D=W、罚没以 `ThreeNodeDrillTest` 和 `AnchorFlowTest.slashBadCall` 为准 |
| **M6 开发者面** | 完成 | `chain_*`、`/chain`、`AbiCodec`、能读能签名的 `chain` 命令。`#[xdag::contract]` 分发内存宿主。手写 wasm 是旧夹具，selector 0，不是链上 ABI。rustc wasm 在编译器上跑过。`abi.ts` 和 Rust 组行内 CALL、超 256 字节的 CALL 分片链，以及 DEPLOY、ANCHOR、CLAIM、CHALLENGE | CALL、DEPLOY、ANCHOR、CLAIM、CHALLENGE 与 `ChainBlockBuilder` 字节一致（`ClientCallSignTest`、`ClientExtSignTest`、`abi.test.mjs`） |
| **M7 testnet 激活** | 完成 | `ActivationObservation`：未来高度、H 前后两份快照、`ChainConsistencyCheck` 零命中、一次挑战、28 天。`watch` 齐了才 `ready`，`mainnet` 齐了才 `allowed`，不写高度 | 治理没有把 H 写进 testnet / mainnet，两者仍是 `Long.MAX_VALUE`。28 天没有在共享网上走过；测试把时钟拨过 `MIN_WINDOW_MS` |

### 13.3 每个子项目的固定流程与门禁

brainstorming（子项目 spec，以本文对应章节为起点）→ writing-plans（TDD 任务）→ subagent-driven 实施（每任务规格评审 + 质量评审）→ 整体终审 → 全量测试 + 许可证 → 规格同步 → 记忆。任何"Important 及以上"评审项未关闭不得进入下一子项目。

### 13.4 规模估计

| 子项目 | 任务数（估） | 计划数 |
|--------|-------------|--------|
| SP0b-1 / -2 / -3 | 9 / 10 / 9 | 3 |
| SP1 | 28 | 2 |
| SP2 | 11 | 1 |
| SP3 | 28 | 2 |
| SP4 | 16 | 1 |
| SP5 | 22 | 2（RPC/CLI；SDK/DApp） |

---

## 14. 风险矩阵与待决事项

| # | 事项 | 影响子项目 | 决策时点 | 当前倾向 |
|---|------|-----------|---------|---------|
| R1 | 字段码 0x0F 与 dev-evm 冲突（E11/D3） | 合入 develop | SP0b-1 前 | 已决：合入 develop 前归档 dev-evm。本分支不重编码 `0x0F`，不删任何分支 |
| R2 | Chicory 版本、编译模式退化、`-Xss`（E4） | SP1-1 | SP1 spec | 解释器为仲裁真相；`WasmEngine` 可替换 |
| R3 | SHA-256 vs blake3（E10） | SP1-2 | M3 前 | 基准决定；激活前定死 |
| R4 | 经济参数（`minBond`、罚没比例、`maxWithdrawPerWindow` 公式）（E9/S2） | SP3 | M4 前 | SP3 经济分析 + testnet 数据 |
| R5 | L1 存储无界增长（E7） | 运营 | testnet 观察期 | 已终局锚定前的分片载荷本地剪枝（v1 可选实现，SP0b-3 之后评估）。规格：`2026-12-02-xdag-chain-sp6-v2-extensions-design.md` §9，代码已做，EVM 为子集 |
| R6 | `canUseInput` 与 `AddressStore` 耦合限制锁外验签覆盖率 | SP0b-2 | SP0b-1 基线后 | 先覆盖块内公钥路径 |
| R7 | 矿池即排序者（S3）、可组合性引力（S4） | 产品 | v2 | 反 MEV 排序模式与编织锚定留 v2。规格：`2026-12-02-xdag-chain-sp6-v2-extensions-design.md` §4 与 §7，代码已做，EVM 为子集 |
| R8 | 过渡模式 `subscribeAll` 下单节点承担全部执行 | SP4/运营 | M5 | 多核并行执行不同链；testnet 负载测试。规格：`2026-12-02-xdag-chain-sp6-v2-extensions-design.md` §10，代码已做，EVM 为子集 |
| R9 | `unApplyBlock` 费用反向修复（SP0a 规格 G11，提交 79705de6）只修以后的回滚。没有标记能认出哪些块用过旧除数，不写费用重放工具。见过旧回滚的库留着静默偏低的发送方余额（或偏高的金库） | devnet/testnet 运维 | 主网激活前 | 已决：见过旧回滚的库重同步或从快照重灌。主网无存量。修复无条件生效，不设激活高度 |

---

## 15. 附录

### 15.1 消息码与 RPC 现状（已核实）

- P2P 在用码点：0x00–0x05、0x10–0x1F。`0x1B–0x1F` 已是链订阅、快照和证明（2026-11-07），不再空闲。
- 原生 RPC `xdag_*`（`XdagApi`）保持不变；`chain_*` 由 `ChainRequestHandler` 注册到同一 JSON-RPC 服务器。激活前拒绝。`/chain` WebSocket 推送回执、事件和锚定。

### 15.2 `CHAIN_L1` 前缀总表（含预留）

| 前缀 | 用途 | 引入 |
|------|------|------|
| 0x00 META | schema | SP0a |
| 0x01–0x03, 0x07, 0x0C–0x0E | 注册表/合约/代码/计数/输入/引用计数/反向索引 | SP0a |
| 0x04 BOND、0x05 ANCHOR_HEAD、0x06 ANCHOR（短键 + 败者长键）、0x09 HEIGHT_TRIGGER、0x0A CHALLENGE、0x0B SEGMENT_CURSOR | SP3（部分，已进状态哈希） |
| 0x08 CLAIMED、0x10 SETTLEMENT_JOURNAL | SP2 |
| 0xFE LOCAL_META（不进哈希，预留） | 未使用 |
| 0xFF SNAPSHOT_HASH（不进哈希） | SP0a |

### 15.3 术语

同总规格 §21；新增：**切片 SPx-y**、**journal（划账日志）**、**预验证（PreValidated）**、**LAST_COMPLETED_MAIN（`BlockStore` 里的最后完整 `setMain` 高度标记）**。
