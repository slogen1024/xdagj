# SP6：v2 扩展（编织锚定、EVM 链、BATCH、反 MEV、DA、剪枝、分链执行）

> 日期：2026-12-02
> 分支：`dev-dag-contract`
> 上级文档：`2026-09-13-xdag-chain-contracts-design.md`（总规格）、`2026-09-17-xdag-chain-contracts-program-design-and-roadmap.md`（路线图）
> 状态：已实现。EVM 是 §5 的子集，没实现的 Cancun 操作码让这笔调用失败。见 §15。
> 同级：SP0a（块格式）。本文不改 SP0a 已落地的 v1 解码。

---

## 0. 一句话

在 v1 七种扩展块之上，加一种密度块、一种可选链虚拟机、一种可选排序、一种不进 L1 有效性的采样协议，并把已经预留的 `ANCHOR` flags.bit0 定义成闭合的多链锚定。终局后的分片剪枝和 `subscribeAll` 的多核分链是节点本地行为，不进块字节。

原子跨链和编织锚定是同一件事，写在 §4。`CLAIM` 的 flags.bit0（收款人是链金库）不在此列。

---

## 1. 范围

### 1.1 包含

| # | 节 | 交付 |
|---|----|------|
| 1 | §4 | `ANCHOR` flags.bit0 编织锚定，以及只读对等链前状态的跨链调用 |
| 2 | §5 | 链配置 b16 选择 wasm 或 EVM。EVM 用 sha256 地址。不碰字段码 `0x0F` |
| 3 | §6 | kind `0x08` BATCH。空参数内层调用 102 字节 |
| 4 | §7 | 链配置 b17 选择 DFS 或按块哈希排序 |
| 5 | §8 | `0x20` / `0x21` 采样。Reed-Solomon。缺字节不步进 |
| 6 | §9 | R5：终局后删除 CHUNK 原始 512 字节，保留 `BlockInfo` |
| 7 | §10 | R8：无依赖的链 fork-join，`D = 0` 和编织集合串行 |
| 8 | §12 | 以后要写的测试名和断言。本次不建测试类 |

### 1.2 不包含

- 链级 gas 治理、改主链出块节奏、用别的共识换掉 `subscribeAll`。
- MetaMask、`eth_*` RPC、把 `dev-evm` 合进本分支、改 `XDAG_FIELD_EXT(0x0F)`。
- 任何 Java / Rust / 配置文件的修改。§13 的父文档只加指针。

---

## 2. 原则

| # | 原则 | 后果 |
|---|------|------|
| **P1** | EXT 仍然不影响 L1 有效性 | `tryToConnect` 不读 EXT，不读采样结果。格式错误或数据还没到的扩展块仍是合法 L1 块 |
| **P2** | 共识分叉只在 `chain.sp6.activation.height` 之后 | 该高度之前，解码与今天的 v1 代码相同：非零 `ANCHOR` flags、`ChainConfigExt` 的 b16..31、CALL 的未知 flag 位都是 `RESERVED_NONZERO`；kind `0x08` 不产生输入 |
| **P3** | 执行结果与串行循环逐链相同 | R8 可以换调度，不能换每条链的 `CHAIN_EXEC` 字节和发布出的锚定体 |
| **P4** | 解码不抛异常 | 新解码沿用 `ExtResult`。构造期越界可以抛 `IllegalArgumentException`，解码路径不可以 |
| **P5** | 剪枝不改块哈希 | 块哈希覆盖 512 字节。剪掉的是库存里的原始字节，不是把载荷改写成哈希再写回去 |
| **P6** | 缺数据的执行者不准发另一个根 | 采样失败则该高度 `ready = false`。不允许把 `DATA_UNAVAILABLE` 写进锚定承诺 |

---

## 3. 激活

新配置 `chain.sp6.activation.height`，主块高度，含本高度。三网默认 `Long.MAX_VALUE`。不写进已发布的 `xdag-*.conf`，覆盖方式和 `chain.activation.height` 相同。它是共识项。

v1 的 `chain.activation.height` 不变。SP6 高度低于 v1 激活高度时，SP6 规则仍不生效：链语义本身还没开。

节点本地项，不受这个高度约束：

| 键 | 默认 | 节 |
|----|------|----|
| `chain.pruneFinalizedChunks` | `false` | §9 |
| `chain.exec.parallelism` | `1` | §10 |

`chain.exec.parallelism = 1` 就是今天的串行循环。大于 1 才启用 §10 的调度。两者都不进链配置字段，也不进快照哈希。

激活高度之前确认的 DEPLOY，b16..31 必须仍是 0。已存在的链不能改 vm 和排序。这两字节只在「确认高度 ≥ SP6 高度」的新建链 DEPLOY 里合法。

---

## 4. 编织锚定与原子跨链

### 4.1 和 CLAIM 的分界

`ClaimExt` 的 header flags.bit0 仍是 `FLAG_TO_CHAIN_VAULT`：收款人是目标链金库。跨链转值、`0x08` 认领键、`onSourceVoided` 的既有语义都不变。

编织用的是 `AnchorExt` 的 flags.bit0。v1 `AnchorExt.decode` 见到任何非零 flags 就返回 `RESERVED_NONZERO`。SP6 高度之后，只有 bit0 合法，其余位仍是 `RESERVED_NONZERO`。

### 4.2 两种锚定

| flags | 载荷 | link | 行为 |
|-------|------|------|------|
| `0x00` | 3 字段，与 v1 相同。第三字段 b16..31 仍必须是 0 | 3 个：上一锚定、高度 `seq` 的主块、承诺链首片 | 与今天相同 |
| `0x01` | 4 字段。前三字段与 v1 相同，第四字段是 `braidRoot`（32 字节） | 4 个：前三个与 v1 相同，`link[3]` 是编织体分片链首片 | 本节 |

字段预算：`header + nonce + INPUT + OUTPUT + pubkey + sig×2 + 扩展头 + 4 载荷 + 4 link = 16`。没有 remark 的空位。构造器超出 16 字段必须失败，不能截断类型掩码。

`payload[0]` 仍是这一步执行之后的状态根。它不进编织记录。原因见 §4.3。

### 4.3 编织记录

编织体是一条普通 CHUNK 链。拼接后的数据字节是 N 条记录，每条 92 字节，记录之间没有填充：

| 偏移 | 长度 | 字段 |
|------|------|------|
| 0 | 20 | `chainId` |
| 20 | 8 | `seq`，u64 小端，等于该成员锚定头里的 seq |
| 28 | 32 | `anchorHash` |
| 60 | 32 | `stateRoot` |

`totalLen = 92 × N`，否则这张锚定在链层无效（L1 块仍有效）。`N` 的范围是 2..64。`N = 1` 无效。64 × 92 = 5888 字节，按每片 352 字节计最多 17 片。

`anchorHash` 是该成员**上一张**规范锚定的块哈希，也就是本张锚定的 `link[0]`。创世锚定的 `link[0]` 仍是链的 DEPLOY 块。它不能是本张锚定的块哈希：本张锚定的哈希覆盖 `link[3]`，而 `link[3]` 指向含有这条记录的分片链，两者互相包含，没有不动点。

`stateRoot` 是该成员在步进本 `seq` **之前**的状态根（`seq - 1` 的 head；链还没有 head 时是空状态根）。不是 `payload[0]`。`payload[0]` 要等这一步跑完才知道，而编织根必须在跑之前就定下来。

`braidRoot = sha256(按 chainId 无符号升序排列后的 92 字节记录直接拼接)`。同一组的每张锚定携带同一个 `braidRoot`。排序键是记录的前 20 字节。`chainId` 重复则整组无效。

本链那一条必须满足：`chainId` 等于锚定头里的 chainId，`seq` 等于锚定头里的 seq，`anchorHash` 等于本块 `link[0]`，`stateRoot` 等于步进前的 head。

### 4.4 闭合

一组锚定闭合，当且仅当：

1. 每条记录都能按 `anchorHash` 找到块，该块解码为 flags.bit0 = 1 的 ANCHOR，其 `braidRoot` 与本组相同。
2. 每张成员锚定的 `link[1]` 是同一个主块，并且头里的 `seq` 等于记录里的 `seq`。
3. 记录里的 `stateRoot` 等于该成员步进前的 head。
4. 成员集合与记录集合相同。

成员块还没到：这一步 `ready = false`，稍后重试，不把锚定判死。成员块到了但对不上：这张锚定不是规范锚定。L1 块保持有效。

### 4.5 跨链调用

不新增 kind，不新增 L1 字段。跨链调用就是普通 CALL 或 BATCH。宿主只读对等链的前状态。

wasm 宿主新增 `braid_get(chain_ptr, chain_len, key_ptr, key_len, out_ptr, out_cap) -> i32`。`chain_len` 必须是 20。返回值的长度写入 `out_ptr` 的容量之内；键不存在返回 0 长度，这是成功。下列情况调用失败（执行状态 `FAILED`），锚定仍然有效：

- 本高度没有闭合的编织，或 `chainId` 不是成员。
- 本地持有的该成员前状态根不等于记录里的 `stateRoot`。

EVM 用预编译地址 `0x0000000000000000000000000000000000000100`。输入 `chainId(20) ‖ key`，输出是值的原始字节。失败条件与上面相同，预编译返回空并置失败位，整笔调用回滚它自己的状态写入，同高度的其他输入继续。

调用方读到的是前状态，不是同高度其他链的后状态。因此编织成员之间没有同高度的写后读。

本节点若未订阅某个成员、本地没有那条前状态：这一步 `ready = false`，不改用「调用失败」往下跑。否则订阅不全的节点会算出另一个状态根。`subscribeAll` 的节点持有全部前状态，不会因此停住。

### 4.6 回滚与终局

任一成员在共同终局之前被 VOIDED：每个尚未终局的成员把本高度的执行滚回 `seq - 1`，包括被作废的那一条自己。其他成员走现有 `ChainExecDriver.onSourceVoided`。自己这一条直接 `rewindTo(chain, seq - 1)`。`D == W` 不回滚的既有规则只约束跨链交付，不豁免这一次编织回滚。

终局是共同的。任何一张成员锚定都不单独进入 `FINAL`，直到同 `braidRoot` 的每一张都过了挑战窗且没有被 VOIDED。然后在同一个主块高度把整组标成 `FINAL`。已经 `FINAL` 的锚定不再被编织回滚拉回来。共同终局是为了不让「一张已经 FINAL、另一张才被 VOIDED」发生。

---

## 5. EVM 链

### 5.1 链配置尾部

`ChainConfigExt` 今天是 `gasPriceNano u64 ‖ deliveryDelayD u32 ‖ maxCallGas u32 ‖ b16..31 零`。SP6 高度之后的新建链把尾部改成：

| 偏移 | 长度 | 字段 |
|------|------|------|
| 16 | 1 | `vm`。`0` = wasm，`1` = EVM |
| 17 | 1 | `order`。`0` = DFS（§7），`1` = 按块哈希排序 |
| 18 | 14 | 必须是 0。非 0 → `RESERVED_NONZERO` |

`vm`、`order` 的其他值 → `RESERVED_NONZERO`。SP6 高度之前，b16..31 任一非 0 仍是 `RESERVED_NONZERO`，与今天的 `ChainConfigExt.decode` 相同。

执行器按 `vm` 选 `ChainVm`。`vm = 0` 的路径就是现在的 wasm 路径，状态根公式不变。

### 5.2 地址

L1 地址和链身份继续用 sha256，不用 keccak。

- 新链 `chainId = sha256("xdag-chain" ‖ deployBlockHash)[0..20]`，与 v1 相同。
- DEPLOY 出来的合约 `sha256("xdag-contract" ‖ deployBlockHash)[0..20]`，与 v1 相同。
- EVM `CREATE`：`sha256("xdag-evm-create" ‖ chainId ‖ sender ‖ nonce u64 LE)[0..20]`。
- EVM `CREATE2`：`sha256("xdag-evm-create2" ‖ chainId ‖ sender ‖ salt 32 ‖ sha256(initcode))[0..20]`。

`nonce` 是该发送方在本链上已经成功的 `CREATE` 次数，从 0 起，u64 小端。它不是 L1 交易 nonce。域字符串是 ASCII，没有长度前缀，直接拼接。keccak 只出现在 EVM 字节码里面的 `KECCAK256` 操作码。

### 5.3 调用信封

不使用 EIP-2718 交易，也没有 `XDAG_FIELD_EVM_TX_REF`。一笔 EVM 调用就是一张 CALL 或 BATCH 里的一条内层记录。

送进 VM 的 calldata 是：头里的 4 字节 selector 按头里的字节序（CALL 头的 b22..b25，或 BATCH 记录里 selector 的 4 字节原样）接上 args。`msg.value`：CALL 用记入发送方链余额的那笔金额；BATCH 用内层记录的 `value u64`。`gas` 用记录里的 `gasLimit`。

区块上下文：

| 操作码 | 值 |
|--------|----|
| `COINBASE` | 本链 `chainId`（20 字节） |
| `CHAINID` | `chainId` 前 8 字节的 u64 小端 |
| `DIFFICULTY` / `PREVRANDAO` | 0 |
| `BASEFEE` | 本链 `gasPriceNano` |
| `BLOBBASEFEE` | 0 |
| `BLOCKHASH(n)` | `n` 落在 `(seq-256, seq)` 内时，取该主块高度的 XDAG 块哈希；否则 32 字节 0 |

其余操作码按 Cancun。没有 blob 交易，没有信标根。`SELFDESTRUCT` 按 Cancun：只在同一笔交易里创建的合约上发送余额。仲裁用解释器；允许另有一个更快的引擎，但状态根必须和解释器相同。wasm 链不加载这个引擎。

---

## 6. BATCH

### 6.1 块

新 kind `BATCH = 0x08`，接在 `CLAIM(7)` 之后。`ExtKind.fromCode` 只追加，不重排。

SP6 高度之前，处理器把 kind `0x08` 当成 `fromCode` 返回 null：不写输入行。高度之后它是该链的一个输入，和 CALL 走同一个金库门（付费块恰好付给本链金库）。

头 32 字节：

| 偏移 | 长度 | 字段 |
|------|------|------|
| 0 | 1 | kind `0x08` |
| 1 | 1 | flags。bit0 = 带 DA（§8）。其余位必须是 0 |
| 2 | 20 | `chainId` |
| 22 | 2 | `count`，u16 小端，内层调用条数 |
| 24 | 8 | 必须是 0 |

| flags.bit0 | 载荷 | link |
|------------|------|------|
| 0 | 空 | 恰好 1 个：调用分片链首片 |
| 1 | 恰好 1 字段：`dataRoot` | 恰好 2 个：调用分片链、校验分片链 |

字段预算：固定 8 字段（header、nonce、INPUT、OUTPUT、pubkey、两个 SIGN_OUT、扩展头）。不开 DA 时再加 1 个 link，共 9。开 DA 时再加 1 个载荷和 2 个 link，共 11。

`count = 0` 或 `count > 65535` 不可能出现在 u16 里；`count = 0` 是 `BAD_LENGTH`。拼接后的调用字节必须刚好被 `count` 条记录耗尽，有剩余或中途不够都是 `BAD_LENGTH`，整张 BATCH 记 `INVALID_FORMAT`，不执行任何内层调用。

L1 费用沿用 CALL 的 `feeCovers`：调用链的片数，加上 DA 时校验链的片数，乘 `chunkFee`。内层调用不再另付 L1 费。

### 6.2 内层记录

分片链的数据字节按 CHUNK 的 `seq` 拼接后再切记录。记录可以跨过 352 字节的片边界。空参数记录 102 字节：

| 偏移 | 长度 | 字段 |
|------|------|------|
| 0 | 64 | `sig` = `r(32) ‖ s(32)` |
| 64 | 20 | `contract` |
| 84 | 4 | `selector` |
| 88 | 8 | `value`，u64 小端，链内金额 |
| 96 | 4 | `gasLimit`，u32 小端 |
| 100 | 2 | `argsLen`，u16 小端 |
| 102 | `argsLen` | `args` |

总长 `102 + argsLen`。总规格 §15.3 的「约 110B、3.7 笔/片」以本节为准：空参数 102 字节，满片 352 / 102 ≈ 3.45 笔。父文档正文这次不改。

签名预映像，域字符串是 ASCII，直接拼接：

```
"xdag-batch-v1" ‖ chainId(20) ‖ contract(20) ‖ selector(4) ‖ value u64 LE ‖ gasLimit u32 LE ‖ argsLen u16 LE ‖ args
```

`hash = sha256(预映像)`。`r`、`s` 都在 `[1, n)`，并且 `s ≤ n/2`，`n` 是 secp256k1 群阶。高 `s` 直接拒绝，不再尝试恢复。恢复与 `HostAbi` 的 `secp256k1_recover` 相同：65 字节签名，前 64 字节是 `r‖s`，最后一字节是 recid；先试 0 再试 1。第一个能恢复出压缩公钥的 recid 胜出。发送方是该公钥的 `ECKeyPair.toAddress()`，20 字节，和 CALL 块 `XDAG_FIELD_INPUT` 用的地址相同。两个 recid 都失败，或 `gasLimit` 不在 `[1, maxCallGas]`：这一条内层调用失败，同批后面的继续。

批内顺序就是拼接顺序。打包者决定这个顺序。用户不想被打包者排序时，发单笔 CALL。

同一条链上，同一个 `sig` 只能成功纳入一次。花费集合放在该链的变更集里，不放进合约能写的存储。键是 `sha256("xdag-batch-spent-v1" ‖ sig)`，值是纳入它的 BATCH 块哈希。`rewindTo` 随变更集一起恢复。第二次纳入：这一条内层调用 `INVALID_FORMAT`，同批其他条继续。空花费集不改变 CALL 的承诺。BATCH 输入的承诺预映像是 v1 `ProofBodies.commitment` 的输入，再追加 32 字节 `spentRoot`（这一步结束时花费集合的 sha256，按键排序后拼接再哈希；集合为空时是 `sha256("")`）。CALL 的承诺字节保持 v1，已有锚定不用重算。

内层 `value` 从发送方链余额扣，作为 `msg.value` 记给合约。余额不够则这一条 `FAILED`。gas 预扣与 `ChainExecutor` 单笔调用相同。一条失败不回滚同一批里已经成功的前面那些条。

每条内层调用的 `contract` 必须属于本链。不属于的，这一条 `INVALID_FORMAT`。

---

## 7. 反 MEV

只由 §5.1 的 `order` 决定。`order = 0` 时，确认调用的顺序仍是 `PendingCalls.dfs`。`order = 1` 时，同一主块高度上已经通过金库门的 CALL 块和 BATCH 块按 `Block.getHash()` 无符号字节升序排列。哈希相等时保持它们在 `dfs` 结果里的相对顺序。BATCH 内部顺序不变。

同一高度的奖励、交付消息、DEPLOY 仍按现在的顺序放在调用段前面。`order = 1` 也不把 CALL 排到同高度 DEPLOY 前面。

pending 视图用同一个比较器，作用在当时的 pending 集合上。这是共识顺序：状态根承诺它。节点没有单独的开关。

矿池仍能决定把哪些块链进主块，也能决定一个 BATCH 里面的顺序。本节只去掉「DFS 遍历序由出主块的矿池临时决定」这一层。

---

## 8. DA 采样

### 8.1 不进 L1

采样失败、校验数据还没到，都不改变 `tryToConnect` 的结果。全量保存每一片仍然合法，这样的节点不发 `0x20`。

消息码 `0x00`–`0x1F` 已占用。`0x17` 继续留空，不复用。新消息用大端，和 `ChainCodec` 一样，尾部多余字节拒绝。

### 8.2 符号与纠删

源字节是 CHUNK 链的数据拼接（不含片头）。切成 352 字节的符号，最后一符用 0 补满。`k = ceil(totalLen / 352)`。`k = 0` 没有 DA。

条带宽度 `Kmax = 128`。第 `i` 条带的源符号下标是 `[i*128, min(k, (i+1)*128))`，`k_stripe` 是这个区间的长度。`n = 2 * k_stripe`。Reed-Solomon，GF(2^8)，约化多项式 `0x11D`，生成元 2，系统码：源符号占求值点 `0 .. k_stripe-1`，校验符号占 `k_stripe .. n-1`。

`dataRoot` 是源符号的默克尔根，不含校验符号。叶子 `leaf_i = sha256(i u32 LE ‖ symbol_i)`，`i` 是全局下标。内部节点 `sha256(left ‖ right)`。奇数个节点时复制最后一个。证明从叶子走到根；在第 0 层，下标为奇数时兄弟在左边，然后下标右移 1 位，逐层重复。

校验符号按条带顺序拼接，每个 352 字节，放进普通 CHUNK 链。CALL 或 BATCH 上的 `dataRoot` 必须等于这条调用链的默克尔根，校验链必须等于上述编码。对不上是 `INVALID_FORMAT`，不是缺数据。

### 8.3 CALL 上的位置

CALL 的 flags.bit0 仍是「参数走分片链」。SP6 高度之后新增 bit1 = `0x02`，表示 DA。它只有在 bit0 同时置位时合法。此时载荷恰好一个字段 `dataRoot`，`argsLen = 0`，link 恰好两个：参数链、校验链。其他 flag 位仍是 `RESERVED_NONZERO`。SP6 高度之前，bit1 是未知位，`RESERVED_NONZERO`，与今天的 `CallExt.decode` 相同。

BATCH 的位置在 §6.1：flags.bit0 和载荷第一字段。

块哈希已经覆盖 `dataRoot`。`ProofBodies.commitment` 的 v1 布局不改。BATCH 只按 §6.2 追加 `spentRoot`。

### 8.4 消息

`0x20 DA_SAMPLE_REQUEST`，固定 52 字节：

| 字段 | 宽度 | 端序 |
|------|------|------|
| `requestId` | u64 | 大端 |
| `chunkHead` | 32 | 原样 |
| `symbolIndex` | u32 | 大端 |
| `nonce` | u64 | 大端 |

`0x21 DA_SAMPLE_REPLY`：

| 字段 | 宽度 | 说明 |
|------|------|------|
| `requestId` | u64 大端 | 回声 |
| `status` | u8 | `0` OK，`1` ABSENT，`2` PRUNED（§9） |
| 以下仅 `status = 0` | | |
| `chunkHead` | 32 | |
| `symbolIndex` | u32 大端 | |
| `symbol` | 352 | |
| `proofCount` | u8 | |
| `proof` | `proofCount × 32` | 自叶向根的兄弟 |

一次请求一个符号。回复要能放进现有帧；一条证明在 `k ≤ 128` 时不超过 8 个兄弟，远小于 `ChainCodec.MAX_PAYLOAD`。

### 8.5 执行者见到缺字节

步进之前必须持有源字节：本地有原始片，或者用收到的符号把每一条带重建出来。重建需要该条带 `n` 个符号里的任意 `k_stripe` 个。

做不到：这一高度 `ready = false`，不 `step`，不发布锚定。本地查询可以把这个输入显示为 `InputStatus.DATA_UNAVAILABLE`，码 `4`，只追加、不重排已有的 `OK=0`、`INVALID_FORMAT=1`、`INVALID_FEE=2`、`CODE_TOO_LARGE=3`。这个码不写入已锚定 seq 的承诺。字节后来到齐，就按普通 OK 路径执行。已经发布的锚定不会因为别人缺数据而改根。

全量节点的本地存储里有字节，不会进入这个状态。

---

## 9. R5 终局后剪枝

节点本地。默认关。配置 `chain.pruneFinalizedChunks = false`。

打开之后，一张锚定进入 `FINAL`（编织锚定则是 §4.6 的共同终局）时，删除被这张锚定消费过的 CHUNK 块的原始 512 字节。范围是 `(prevSeq, seq]` 里那些输入引用到的调用链、参数链、代码链，以及这张编织锚定自己的编织体。

删除的是块库里的原始字节。`BlockInfo`（哈希、link、flags、时间）留下。不改写块体，因此哈希不变，sum 和 DAG 继续用哈希走。`getBlockByHash(hash, false)` 仍然返回 `BlockInfo`。`getBlockByHash(hash, true)` 拿不到原始字节。

`ChunkChain.assemble` 在这种块上返回新的 `ExtError.CHUNK_PRUNED`，只追加到 `ExtError` 末尾。调用方失败关闭，不能把缺省字节当成空载荷。

终局之前不剪。挑战和编织回滚还要这些字节。`CHAIN_L1` 里的代码 blob、`CHAIN_EXEC` 里的状态不在本节的删除范围里。代码已经进了代码库之后，CHUNK 原始字节仍然要留到对应锚定 `FINAL`。

被请求原始块时按不存在回复，不回半块。采样回复用 §8.4 的 `status = 2`。别的节点可以仍保存着原始字节；剪枝不是共识，不要求全网同时删。

---

## 10. R8 多核分链

今天 `ChainExecDriver.onSetMainEnd` 在 `while (progress)` 里按 `chains()` 串行 `step` 然后 `publish`。`chains()` 的顺序是 `CHAIN_L1` 里 `0x01` 键的字典序。`D = 0` 的目的链会在同一次调用里读到源链刚刚 `publish` 的结果；源链排在后面时，靠外层 `while` 再转一圈。

`chain.exec.parallelism = 1` 时保持这个循环，字节都不许改。大于 1 时允许换调度，但每条链的执行结果必须和这个循环相同。比较的是每条链的 `CHAIN_EXEC` 和发布出的锚定体，不是日志交错。

同一条链的 `seq` 不并行。

一个高度上可以放进同一次 fork-join 的链，是同时满足下面三条的：

1. 它这一步不读取「同一次 `onSetMainEnd` 里另一条也在步进的链」刚发布的交付。`D = 0` 且源链本轮会 `publish` 时，目的链不在这组里。
2. 它不属于本高度已闭合的编织集合。
3. 它的前一个 `seq` 已经做完。

这组链 fork-join。`publish` 的结果在 join 之后才对下一轮可见。

然后处理屏障，屏障内按 `chains()` 的顺序在一个线程上跑：

1. 本高度每个闭合编织集合。集合之间按成员里最小的 chainId 排序。集合内按 `chains()` 顺序 `step`。步进前全体成员的前状态必须已经就绪（§4.5）。
2. 剩下的 `D = 0` 依赖，仍按 `chains()` 顺序。

外层 `while (progress)` 保留。某一轮 nobody 步进则结束。

编织成员只读前状态，本来可以并行。这里仍串行，是为了和今天的循环在「同高度还有 `D = 0` 交付」时写同一批字节。没有这种边的链才并行。

---

## 11. 不变量

1. SP6 高度之前，任意块的链层判定与 v1 解码相同。kind `0x08` 没有输入行。
2. `tryToConnect` 的接受/拒绝不依赖 flags、kind `0x08`、采样回复、剪枝开关、并行度。
3. `flags = 0` 的锚定与 `vm = 0, order = 0` 的 wasm 链，状态根和承诺字节与 SP6 代码不存在时相同。
4. 编织记录的 `anchorHash` 不是本张锚定的块哈希。`braidRoot` 在步进之前就已经确定。
5. 闭合编织在共同终局之前，没有任何成员是 `FINAL`。一个成员被 VOIDED 时，其他未终局成员滚回同一个 `seq - 1`。
6. `order = 1` 只重排调用段里的 CALL 和 BATCH。DEPLOY、奖励、消息的相对顺序不变。BATCH 内部顺序不变。
7. 同一个 `(chainId, sig)` 不会有两次成功的内层执行。回滚之后该 `sig` 可以再次被纳入。
8. 缺源字节的节点不发布锚定。`DATA_UNAVAILABLE` 不出现在已锚定 seq 的承诺里。
9. 剪枝前后，被剪块的哈希、`BlockInfo` 的 link 和 flags 不变。sum 仍能按哈希同步。
10. `parallelism > 1` 与 `parallelism = 1` 在同一批块上，每条链的执行库逐字节相同。

---

## 12. 测试表

本次不建测试类。实现时按下表写。

| 用例 | 断言 |
|------|------|
| `AnchorExtTest.v1FlagsStillRejectedBeforeSp6` | 高度未到时 flags.bit0 仍是 `RESERVED_NONZERO` |
| `AnchorExtTest.braidRoundTrip` | flags.bit0、第四载荷、第四 link 往返；第 17 个字段构造失败 |
| `BraidTest.rejectsSelfHashCycle` | 记录里的 `anchorHash` 等于本块哈希时闭合失败 |
| `BraidTest.closedSetSameMainAndRoot` | 两链同一主块、同一 `braidRoot` 才闭合；缺一块时 `ready = false` 而不是无效 |
| `BraidTest.voidRewindsEveryMember` | 一个成员 VOIDED，另一个未终局成员回到 `seq - 1`；`FINAL` 之后不再滚 |
| `BraidTest.getReadsPreStateOnly` | `braid_get` 读到的是步进前的值；同高度对方的写入不可见 |
| `ChainConfigExtTest.tailZeroBeforeSp6` | b16 非 0 在激活前失败；激活后 `vm=1, order=1` 通过；b18 非 0 仍失败 |
| `EvmAddressTest.createUsesSha256` | `CREATE` / `CREATE2` 等于 §5.2 的公式，不等于 keccak 地址 |
| `BatchCodecTest.emptyCallIs102Bytes` | 空参数记录 102 字节；跨片边界的一条记录能拼回 |
| `BatchCodecTest.highSRejected` | `s > n/2` 的内层调用失败，同批下一条仍执行 |
| `BatchReplayTest.rewindSpendsAgain` | 同一 `sig` 第二次 `INVALID_FORMAT`；`rewindTo` 之后可以再次成功 |
| `OrderTest.hashSortDoesNotPassDeploy` | `order = 1` 时 CALL 按哈希升序，同高度 DEPLOY 仍在调用段前面；BATCH 内部顺序不变 |
| `DaCodecTest.sampleRoundTrip` | `0x20` 52 字节；`0x21` 多一个尾字节被拒绝；`0x17` 仍没有消息码 |
| `DaExecTest.missingBytesDoNotAnchor` | 没有源字节的执行者不 `step`；全量节点的锚定根被缺数据节点在补齐后原样跟上 |
| `PruneTest.keepsHashDropsBody` | `FINAL` 后 `getBlockByHash(h, false)` 仍在，`assemble` 返回 `CHUNK_PRUNED`，哈希不变；终局前不删 |
| `ParallelExecTest.matchesSerialLoop` | `D = 0` 的两链加一条无关链：`parallelism = 2` 与 `1` 的每链执行库相同 |

---

## 13. 父文档

只加指针，不把 v1 里的「不做」改成「已做」，也不改 §15.3 的「约 110B」原文。以本节和 §6.2 为准的数字是 102 字节、约 3.45 笔/片。

- `docs/1113-plan.txt` 末行指向本文，并写明代码已做，EVM 为子集。
- 总规格 §18 的 SP6 行指向本文。
- 路线图 R5、R7、R8 指向本文 §9、§4/§7、§10。

---

## 14. 实现时会动、这次不动的代码

`ExtKind`、`AnchorExt`、`CallExt`、`ChainConfigExt`、`ExtError`、`InputStatus`、`ChainBlockBuilder`、`ChainExecDriver`、`ChainExecutor`、`PendingCalls`、`MessageCode`、`ChainExecStore`（花费集合进变更集）、`AbstractConfig` / `ChainSpec`（两个新的共识/本地键）。wasm 宿主加 `braid_get`。EVM 引擎是新的 `ChainVm`，不从 `dev-evm` 搬字段码。

这些已经落在代码里。EVM 的范围以 §15 为准。

---

## 15. EVM 子集缺口

`vm = 1` 走 `EvmVm`。地址按 §5.2，用 sha256，不用 keccak。keccak 只出现在 `KECCAK256` 操作码里。

已实现：算术与比较、位运算、`KECCAK256`、栈、内存、跳转、`PUSH0`–`PUSH32`、`DUP`/`SWAP`、调用数据与代码复制、`SLOAD`/`SSTORE`、`CALL`/`STATICCALL`/`DELEGATECALL`/`CALLCODE`、`CREATE`/`CREATE2`、`RETURN`/`REVERT`，以及 §5.3 的 `BLOCKHASH`、`COINBASE`、`CHAINID`、`DIFFICULTY`、`BASEFEE`、`BLOBBASEFEE`。预编译只有 `0x100` 的 `braid_get`。

没实现，碰到就让这笔调用 `FAILED`，同高度其他输入继续。不为它们编造 gas：

- `SELFDESTRUCT`
- `TLOAD` / `TSTORE`
- `MCOPY`
- `BLOBHASH` 和其他 blob 数据面操作码。`BLOBBASEFEE` 已实现，按 §5.3 返回 0
- `EXTCODESIZE`、`EXTCODECOPY`、`EXTCODEHASH`、`BALANCE`、`SELFBALANCE`
- `LOG0`–`LOG4`
- `0x01`–`0x0a` 以及除 `0x100` 以外的预编译

gas 只用已实现操作码的 Cancun 基费。没有基费表项的操作码直接失败。
