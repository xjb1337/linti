package com.xjb.linti.domain

enum class AppearanceMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色"),
}

enum class ColorTheme(val label: String) {
    DEFAULT("默认"),
    JADE("青绿"),
    INDIGO("靛蓝"),
    ROSE("玫瑰"),
    AMBER("琥珀"),
    DYNAMIC("动态取色"),
}

enum class FontScale(val factor: Float, val label: String) {
    SMALL(0.875f, "小"),
    STANDARD(1.0f, "标准"),
    LARGE(1.125f, "大"),
    EXTRA_LARGE(1.25f, "较大"),
}
