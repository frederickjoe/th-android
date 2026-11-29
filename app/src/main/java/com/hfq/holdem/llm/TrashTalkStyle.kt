package com.hfq.holdem.llm

/**
 * 垃圾话风格预设。
 *
 * 只描述语言气质和句式，不针对任何现实群体；提示词里仍保留
 * “不发表歧视性言论”和“只针对牌桌表现”的约束。
 */
enum class TrashTalkStyle(
    val id: String,
    val label: String,
    val description: String,
    val prompt: String,
) {
    CLASSIC(
        id = "classic",
        label = "经典牌桌",
        description = "老派损人，短句直接，带点痞气",
        prompt = "用经典牌桌损人风格。",
    ),
    TIEBA(
        id = "tieba",
        label = "贴吧老哥",
        description = "阴阳怪气、楼中楼互喷、玩梗",
        prompt = "模仿贴吧风格。",
    ),
    WEIBO(
        id = "weibo",
        label = "微博吃瓜",
        description = "夸张感叹、热搜体、吃瓜群众",
        prompt = "模仿微博风格。",
    ),
    HUPU(
        id = "hupu",
        label = "虎扑直男",
        description = "直接开团、短促硬刚、偶尔自嘲",
        prompt = "模仿虎扑风格。",
    ),
    XIAOHONGSHU(
        id = "xhs",
        label = "小红书姐妹",
        description = "夸张语气、emoji、假夸真损",
        prompt = "模仿小红书风格。",
    ),
    BILIBILI(
        id = "bilibili",
        label = "B站弹幕",
        description = "抽象玩梗、弹幕感、短句刷屏",
        prompt = "模仿B站弹幕风格。",
    ),
    ZHIHU(
        id = "zhihu",
        label = "知乎理中客",
        description = "装理性、理中客口吻、结尾阴阳",
        prompt = "模仿知乎风格，但不要用“谢邀”“先问是不是”“理性讨论”这类固定开场。",
    ),
    DOUYIN(
        id = "douyin",
        label = "抖音评论区",
        description = "短平快、跟风梗、热评第一",
        prompt = "模仿抖音评论区风格。",
    ),
    ;

    companion object {
        fun fromId(id: String?): TrashTalkStyle =
            values().firstOrNull { it.id == id } ?: CLASSIC
    }
}
