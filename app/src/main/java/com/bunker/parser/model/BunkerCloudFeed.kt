package com.bunker.parser.model

enum class BunkerCloudFeed(
    val title: String,
    val iconEmoji: String,
    val subtitle: String,
    val url: String,
    val mirrorUrl: String
) {
    MIX(
        title = "Микс",
        iconEmoji = "🌍",
        subtitle = "YouTube 4K",
        url = "https://raw.githubusercontent.com/ANT1VEN0M/Bunker-Auto-Engine/main/sub/mix.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/ANT1VEN0M/Bunker-Auto-Engine@main/sub/mix_b64.txt"
    ),
    BS(
        title = "БС",
        iconEmoji = "🤍",
        subtitle = "РФ / РБ",
        url = "https://raw.githubusercontent.com/ANT1VEN0M/Bunker-Auto-Engine/main/sub/bs.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/ANT1VEN0M/Bunker-Auto-Engine@main/sub/bs_b64.txt"
    ),
    GOLD(
        title = "VIP Gold",
        iconEmoji = "👑",
        subtitle = "TOP-25",
        url = "https://raw.githubusercontent.com/ANT1VEN0M/Bunker-Auto-Engine/main/sub/gold.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/ANT1VEN0M/Bunker-Auto-Engine@main/sub/gold_b64.txt"
    ),
    DISCORD(
        title = "Game Booster",
        iconEmoji = "🎮",
        subtitle = "Discord & Brawl",
        url = "https://raw.githubusercontent.com/ANT1VEN0M/Bunker-Auto-Engine/main/sub/discord.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/ANT1VEN0M/Bunker-Auto-Engine@main/sub/discord_b64.txt"
    ),
    WARP(
        title = "WARP MASQUE",
        iconEmoji = "⚡",
        subtitle = "Steam / Anti-DPI",
        url = "https://raw.githubusercontent.com/ANT1VEN0M/Bunker-Auto-Engine/main/sub/warp_masque_hiddify.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/ANT1VEN0M/Bunker-Auto-Engine@main/sub/warp_masque_hiddify_b64.txt"
    ),
    RKP_WL(
        title = "РКП Белый список",
        iconEmoji = "🛡️",
        subtitle = "Обход БС",
        url = "https://raw.githubusercontent.com/RKPchannel/RKP_bypass_configs/refs/heads/main/whitelist.txt",
        mirrorUrl = "https://ghfast.top/https://raw.githubusercontent.com/RKPchannel/RKP_bypass_configs/refs/heads/main/whitelist.txt"
    ),
    RKP_BL(
        title = "РКП Чёрный список",
        iconEmoji = "🖤",
        subtitle = "Обход ЧС",
        url = "https://raw.githubusercontent.com/RKPchannel/RKP_bypass_configs/refs/heads/main/blacklist.txt",
        mirrorUrl = "https://ghfast.top/https://raw.githubusercontent.com/RKPchannel/RKP_bypass_configs/refs/heads/main/blacklist.txt"
    ),
    FACTORY(
        title = "Завод",
        iconEmoji = "🏭",
        subtitle = "443 & 53 DNS",
        url = "https://raw.githubusercontent.com/ANT1VEN0M/Bunker-Auto-Engine/main/sub/factory.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/ANT1VEN0M/Bunker-Auto-Engine@main/sub/factory_b64.txt"
    ),
    ALL_KEYS(
        title = "База всех нод",
        iconEmoji = "🗄️",
        subtitle = "Все ключи Бункера",
        url = "https://raw.githubusercontent.com/ANT1VEN0M/Bunker-Auto-Engine/main/sub/all_keys.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/ANT1VEN0M/Bunker-Auto-Engine@main/sub/all_keys_b64.txt"
    )
}
