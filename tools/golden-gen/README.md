# golden 数据集生成工具

本目录包含从数据库真实切块内容生成/校验 golden 评测数据集的可复现工具链。

## 文件说明

| 文件 | 用途 |
|------|------|
| `spec.txt` | 200 条「问题 + 期望关键词」素材表（制表符分隔，第 1 列问题，其余列关键词） |
| `GenGolden.java` | 读取 spec → 连 MySQL 取目标文献的启用切块 → **逐条校验每个关键词都是切块内容的连续子串**（与评测服务 `contains` 子串匹配语义一致，避免换行断词导致评测 miss）→ **同块全组校验**（某一块须同时包含该 case 的全部关键词，防 ODL 折行断裂词/跨块分布漏过拼接校验）→ 全部通过后写出 `golden-set.json` |
| `CheckGolden.java` | 只校验已生成的 `golden-set.json` 不重新生成（三层：跨块拼接子串 / 单块子串 / 同块全组），修改关键词后跑它回归 |
| `DumpChunks.java` | 连库导出文档与切块全文，用于人工核对素材 |

## 用法

环境要求：MySQL（库名 `ai_helper`，含 `document` / `document_chunk` 表）、JDK 17、mysql-connector-j 依赖。

```bash
# 1) 编译
javac -encoding UTF-8 -cp <mysql-connector-j.jar> GenGolden.java
# 2) 生成并校验（参数：spec.txt 输出路径 目标documentId 库密码 目标条数）
java -Dfile.encoding=UTF-8 -cp ".;<mysql-connector-j.jar>" GenGolden spec.txt golden-set.json 16 123456 200
```

生成成功后把 `golden-set.json` 覆盖到 `src/main/resources/rag-eval/golden-set.json`。

> 约定：关键词必须取自切块正文的**连续子串**（ODL 解析会在换行处插入空格/分词，导致长短语断裂），若某条校验失败，请将关键词更换为切块中的连续短词后再跑。同块全组校验失败说明关键词分散在不同块（评测时永远不会命中），需换成同一块内连续出现的词。

> history（多轮对话）用例不在 spec 中，生成后手动在 `golden-set.json` 补充 `history` 字段（现有 6 条：q004/q009/q023/q038/q054/q070）。

## 校验现有数据集

```bash
javac -encoding UTF-8 -cp <mysql-connector-j.jar> CheckGolden.java
java -Dfile.encoding=UTF-8 -cp ".;<mysql-connector-j.jar>" CheckGolden <golden-set.json路径> 123456 16
```

## 当前数据集

`src/main/resources/rag-eval/golden-set.json` 现有 **200 条**（documentId=16《隐马尔可夫模型的道路拥堵时间预测》），含 6 条多轮对话用例，覆盖：
标题/作者/摘要/关键词、交通拥堵影响因素（气温/能见度/事故/时段）、HMM 原理（S/O/π/A/B）、前向-后向与(改进型)韦尔奇算法、状态转移矩阵与公式符号、表1-8 数值细节、RTMS 采集与实验设置、预测准确率对比、不同实验周期分析、最优路段与最优路径、结束语、参考文献共 15 类主题。

> 2026-08-09 修订：修复 q055（关键词「隐状态」被 ODL 折行拆成「隐 状态」，拼接校验漏过、同块永失配 → 改为「拥堵时间作为隐」）；收紧 q004/q006/q038/q166/q178 五个单关键词用例（补充第二关键词把命中限定到摘要/参考文献块，原「隐马尔可夫模型」命中 12 块、判别力过弱）。200 条已通过三层校验。