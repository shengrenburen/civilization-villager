# AI Service（协议 v1）

Java 模组配套的本地推理服务：HTTP + JSON，只负责在请求给出的 `options` 里选一个 `id`。
契约见仓库根目录 `docs/protocol.md`，本服务不修改该文件。

## 目录

```
app/settings.py    环境变量配置
app/schemas.py     Pydantic v2 请求/响应模型与校验
app/sessions.py    每 entityId 一个会话（容量 + LRU + TTL，删除即焚）
app/prompt.py      紧凑中文提示（可截断，永远保留选项 id 与铁律）
app/backends/      echo / ollama / openai 三个后端
app/engine.py      串行推理、重试、启发式降级、统计
app/main.py        FastAPI 路由与状态码映射
tests/             pytest，全部离线（echo 后端）
```

## 安装与启动

```powershell
cd ai-service
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\run.ps1                      # echo 后端，127.0.0.1:8765
```

`run.ps1` 直接用 `ai-service\.venv\Scripts\python.exe -m uvicorn app.main:app` 启动，常用参数：

```powershell
.\run.ps1 -Backend ollama -Model qwen2.5:0.5b
.\run.ps1 -Backend openai -Model local-model -OpenaiBase http://127.0.0.1:8080/v1
.\run.ps1 -Port 8765 -BindHost 127.0.0.1 -LogLevel debug
```

也可以直接跑：

```powershell
$env:CIV_BACKEND = "ollama"; .\.venv\Scripts\python.exe -m uvicorn app.main:app --host 127.0.0.1 --port 8765
```

## 三个后端

| 后端 | 用途 | 说明 |
|---|---|---|
| `echo` | 开发 / 测试 / CI | 不加载模型；用 `entityId + requestId` 稳定哈希选一个选项，`source=HEURISTIC` |
| `ollama` | 本机 Ollama | `POST /api/chat`，`format=json`，默认模型 `qwen2.5:0.5b` |
| `openai` | llama.cpp server 等 OpenAI 兼容服务 | `POST {base}/v1/chat/completions`，默认 `http://127.0.0.1:8080/v1` |

连 Ollama（先 `ollama serve`，再拉一个 0.5B 小模型）：

```powershell
ollama pull qwen2.5:0.5b
.\run.ps1 -Backend ollama -Model qwen2.5:0.5b
```

连 llama.cpp server（`llama-server -m qwen2.5-0.5b-instruct-q4_k_m.gguf --port 8080`）：

```powershell
.\run.ps1 -Backend openai -Model qwen2.5-0.5b -OpenaiBase http://127.0.0.1:8080/v1
```

## 环境变量

| 变量 | 默认值 | 说明 |
|---|---|---|
| `CIV_HOST` | `127.0.0.1` | 仅监听回环 |
| `CIV_PORT` | `8765` | HTTP 端口 |
| `CIV_BACKEND` | `echo` | `echo` / `ollama` / `openai` |
| `CIV_MODEL` | 空 | 空时 ollama 用 `qwen2.5:0.5b`，openai 用 `local-model` |
| `CIV_OLLAMA_URL` | `http://127.0.0.1:11434` | Ollama 地址 |
| `CIV_OPENAI_BASE` | `http://127.0.0.1:8080/v1` | OpenAI 兼容 base（自动补 `/v1/chat/completions`） |
| `CIV_TIMEOUT_MS` | `20000` | 单次后端 HTTP 超时 |
| `CIV_MAX_SESSIONS` | `2048` | 会话容量，超出按 LRU 淘汰 |
| `CIV_SESSION_TTL_S` | `7200` | 会话空闲过期时间 |
| `CIV_MAX_MEMORY_TURNS` | `8` | 每个会话保留的记忆轮数 |
| `CIV_QUEUE_SIZE` | `256` | 串行推理队列上限，满则 `503` |
| `CIV_PROMPT_MAX_CHARS` | `1200` | 提示总字符上限（256 token 小模型建议 `400`） |
| `CIV_PROMPT_MEMORY_ITEMS` | `4` | 提示里最多带几条最近记忆 |
| `CIV_PROMPT_MEMORY_ITEM_CHARS` | `60` | 每条记忆最多保留字符数 |
| `CIV_HEURISTIC_ON_BACKEND_ERROR` | `1` | 后端不可用时是否直接降级启发式（`0` 则返回 `503`） |
| `CIV_LOG_LEVEL` | `INFO` | 日志级别 |

## 测试

```powershell
cd ai-service
.\.venv\Scripts\python.exe -m pytest
```

全部离线：测试注入 echo/脚本化后端，不访问 Ollama 或 llama.cpp。

## 协议要点与降级语义

- 响应头恒带 `X-Protocol-Version: 1`；请求头声明了非 `1` 版本时直接 `400`。
- `optionId` 只可能来自请求的 `options`；`flavor` 是纯表现层文本（≤120 字），执行层忽略。
- 状态码：`400` 请求校验失败、`422` 模型输出重试后仍不合法（见下）、`503` 后端不可用 / 队列满 / 无合法选项、`504` 推理超时。
- 推理走全局单线程执行器，严格串行；等待数 ≥ `CIV_QUEUE_SIZE` 立即 `503`。
- 失败降级链：模型输出不合法 → 重试一次（第二次只给 id 列表）→ 仍不合法则确定性启发式
  （`kind` + options 顺序 + `entityId` 哈希，`source=HEURISTIC`，`confidence=0.35`）。
  只有连启发式都拿不到合法选项才 `503`，所以正常请求不会返回 `422`。
- 后端连不上默认也降级为启发式（协议第 4 节第 3 条）；把 `CIV_HEURISTIC_ON_BACKEND_ERROR=0`
  可让它返回 `503` 交给 Java 侧本地策略。超时返回 `504`（此时已超出 Java 侧 800ms 预算）。
- 同一会话内重复的 `requestId` 直接回放先到结论（幂等），避免 retry 产生第二条记忆。
- `DELETE /v1/context/{id}` 幂等 `204`，清空该会话全部记忆/决策文本，只累加不含内容的审计计数。
- `GET /v1/context/{id}` 永远 `200`，用 `exists` 表示是否存在（不暴露记忆正文），便于 Java 侧确认"已销毁"。
- `POST /v1/context/{id}/migrate` 原地切换 `tier`，记忆与幂等结论都保留。

## 实现判断（契约没写死的地方）

1. 只校验 `protocol.md` 表格里明确列出的约束（含 `protocolVersion=1`、`options` 3–8 且唯一、
   `options[].id` 匹配 `[A-Z0-9_]{1,48}`、personality/ideology 各维 `[-1,1]`、枚举字段）。
   `kind` 与允许 `tier` 的矩阵、各 kind 的选项数没有在"必须校验"表里，故不在此处拒绝
   （Java 侧会按协议补齐 `ABSTAIN` 凑到 3 项）；`needs`、`mood`、`facts` 也不做范围校验。
2. 协议写 `GET` 不存在可返回 `404`，但交付要求"DELETE 后 GET 返回 exists=false"，
   因此统一 `200 + exists`；`DELETE` 保持 `204` 幂等。
3. 协议提到 `409`（同 `requestId` 不同结论），实现选择幂等回放先到结论（`200`），
   不返回 `409`——这样 Java 超时重试也能拿到稳定答案。
