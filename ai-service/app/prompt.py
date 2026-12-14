"""把一次决策请求压成一段紧凑的中文提示。

硬性要求：
1. 任何提示里都必须出现"只能输出给定选项之一的 id"这条铁律，且选项 id 必须完整；
2. 提示总长度不超过 max_chars —— 记忆、事实、档案按优先级依次裁剪，
   选项描述从"id|标签|描述"逐级压缩到"只给 id 列表"，永不裁掉 id 本身。

给 14M / 256 token 级小模型用时，把 CIV_PROMPT_MAX_CHARS 调到 400 左右即可。
"""

from __future__ import annotations

import logging

from .schemas import DecisionRequest, Kind, Stage
from .sessions import Session

logger = logging.getLogger("civ.ai.prompt")

KIND_LABELS: dict[Kind, str] = {
    Kind.TASK_PRIORITY: "先干哪件活",
    Kind.TOOL_CRAFT_ORDER: "先造什么工具",
    Kind.LOCAL_TACTIC: "局部战术",
    Kind.STYLE_FORK: "建筑风格岔路",
    Kind.TRADE_ACTION: "买 / 卖 / 观望",
    Kind.RESOURCE_DECREE: "本季度建设优先级",
    Kind.DIPLOMACY: "外交动作",
    Kind.INSTITUTION_VOTE: "制度提案表决",
    Kind.WAR_COUNCIL: "战争与和平",
}

STAGE_LABELS: dict[Stage, str] = {
    Stage.INFANT: "婴儿",
    Stage.CHILD: "儿童",
    Stage.TEEN: "少年",
    Stage.ADULT: "成年",
    Stage.ELDER: "老年",
}

HEADER = "你是《我的世界》村庄村民决策器。根据村民处境，从给定选项中挑一个最合理的行为。"
FORMAT_LINE = (
    '只输出一个 JSON：{"optionId":"<选项id>","confidence":0到1,"flavor":"简短口语"}。'
    "不要解释、不要代码块。"
)
# 最后一行永远是铁律，保证"任何上下文"都强约束只能选给定 id
RULE_TEMPLATE = "铁律：optionId 只能填这些 id 之一：{ids}；禁止其它任何 id 或自由行动文本。"


def _clip(text: str, limit: int) -> str:
    """压成单行并截断到 limit 个字符（含省略号）。"""
    flat = " ".join(str(text).split())
    if limit <= 0:
        return ""
    if len(flat) <= limit:
        return flat
    return flat[: max(1, limit - 1)] + "…"


def _signed(value: float) -> str:
    return f"{value:+.2f}"


def _option_blocks(request: DecisionRequest) -> list[str]:
    """三档选项块，从富到简；最后一档只含 id。"""
    rich = "\n".join(
        f"- {option.id} | {_clip(option.label, 24)} | {_clip(option.description, 24)}"
        for option in request.options
    )
    medium = "\n".join(f"- {option.id} | {_clip(option.label, 24)}" for option in request.options)
    only_ids = "选项 id：" + "、".join(option.id for option in request.options)
    return [rich, medium, only_ids]


def _profile_sections(request: DecisionRequest) -> list[str]:
    context = request.context
    sections = [
        (
            f"村民：{_clip(context.name or '无名村民', 16)}"
            f"｜{STAGE_LABELS.get(context.stage, context.stage.value)}"
            f"｜{context.ageDays}/{context.lifespanDays} 天"
            f"｜心情 {_signed(context.mood)}"
            f"｜身份 {request.tier.value}"
        ),
        (
            f"当前：第 {request.gameDay} 天，tick={request.tick}，"
            f"决策 {request.kind.value}（{KIND_LABELS.get(request.kind, request.kind.value)}）"
        ),
    ]
    personality = context.personality
    sections.append(
        "性格(-1..1)："
        f"开放 {_signed(personality.openness)} 尽责 {_signed(personality.conscientiousness)} "
        f"外向 {_signed(personality.extraversion)} 宜人 {_signed(personality.agreeableness)} "
        f"神经 {_signed(personality.neuroticism)}"
    )
    ideology = context.ideology
    sections.append(
        "观念(-1..1)："
        f"经济 {_signed(ideology.economicAxis)} 社会 {_signed(ideology.socialAxis)} "
        f"军事 {_signed(ideology.militaryAxis)}"
    )
    needs = context.needs
    sections.append(
        f"需求：食物 {needs.food:.2f} 安全 {needs.safety:.2f} 归属 {needs.belonging:.2f}"
    )
    return sections


def _memory_section(session: Session | None, memory_items: int, item_chars: int) -> str:
    if session is None or memory_items <= 0 or not session.memories:
        return ""
    items = list(session.memories)[-memory_items:]
    lines = "；".join(_clip(item, item_chars) for item in items)
    return f"记忆（最近）：{lines}"


def _facts_section(request: DecisionRequest, facts_limit: int = 6, value_chars: int = 40) -> str:
    facts = request.context.facts
    if not facts:
        return ""
    parts = [f"{_clip(key, 40)}={_clip(value, value_chars)}" for key, value in sorted(facts.items())[:facts_limit]]
    return "村庄事实：" + "；".join(parts)


def _fit_sections(sections: list[str], budget: int) -> list[str]:
    """按顺序装入弹性段落，装不下的整段丢弃；最后一段允许截断。

    每个段落额外按 1 个换行计费（固定部分已为自身的换行计过费）。
    """
    if budget <= 0:
        return []
    fitted: list[str] = []
    remaining = budget
    for section in sections:
        if not section:
            continue
        cost = len(section) + 1
        if cost <= remaining:
            fitted.append(section)
            remaining -= cost
            continue
        if remaining > 25:
            cut = section[: remaining - 6].rstrip() + "…"
            fitted.append(cut)
        break
    return fitted


def build_prompt(
    request: DecisionRequest,
    session: Session | None = None,
    *,
    max_chars: int = 1200,
    memory_item_max_chars: int = 60,
    memory_items: int = 4,
) -> str:
    """构造首轮提示，保证尽量不超过 max_chars 且始终带完整选项 id。"""
    max_chars = max(120, int(max_chars))
    ids = [option.id for option in request.options]
    rule = RULE_TEMPLATE.format(ids="、".join(ids))
    flexible = (
        _profile_sections(request)
        + [_memory_section(session, memory_items, memory_item_max_chars)]
        + [_facts_section(request)]
    )

    blocks = _option_blocks(request)
    chosen_block = blocks[-1]
    chosen_flex: list[str] = []
    for block in blocks:
        # 固定部分：HEADER、FORMAT、选项块、铁律，以及它们之间的换行
        fixed_len = len(HEADER) + len(FORMAT_LINE) + len(block) + len(rule) + 3
        budget = max_chars - fixed_len
        if budget >= 0:
            chosen_block = block
            chosen_flex = _fit_sections(flexible, budget)
            break
    else:
        logger.warning(
            "选项 id 本身已超过提示上限 max_chars=%d（实际固定部分 %d 字符），已退回 id 列表",
            max_chars,
            len(HEADER) + len(FORMAT_LINE) + len(chosen_block) + len(rule) + 3,
        )

    parts = [HEADER, FORMAT_LINE, *chosen_flex, chosen_block, rule]
    prompt = "\n".join(parts)
    if len(prompt) > max_chars:
        # 只有"连 id 列表都放不下"时才会走到这里；此时保留正确性优先
        logger.warning("提示长度 %d 超过上限 %d（选项 id 过长），仍保留完整 id", len(prompt), max_chars)
    return prompt


def build_retry_prompt(request: DecisionRequest) -> str:
    """第二次尝试用的强约束提示：只给 id 列表，不给标签/描述。"""
    ids = "、".join(option.id for option in request.options)
    return (
        "只输出一个 JSON 对象，不要任何解释或代码块：\n"
        '{"optionId":"<id>"}\n'
        f"optionId 必须且只能是下列 id 之一：{ids}\n"
        "输出其它 id 一律无效。"
    )
