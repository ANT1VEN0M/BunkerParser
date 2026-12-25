package com.bunker.parser.model

/**
 * Public VPN subscriptions maintained by their original GitHub authors.
 * Nodes are community-provided and can become unavailable at any time.
 */
enum class BunkerCloudFeed(
    val title: String,
    val iconEmoji: String,
    val subtitle: String,
    val url: String,
    val mirrorUrl: String
) {
    RU_MOBILE_WL(
        title = "РФ Mobile",
        iconEmoji = "📱",
        subtitle = "Белые списки · Igareck",
        url = "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/Vless-Reality-White-Lists-Rus-Mobile.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/igareck/vpn-configs-for-russia@main/Vless-Reality-White-Lists-Rus-Mobile.txt"
    ),
    RU_MOBILE_BLACK(
        title = "Mobile VLESS",
        iconEmoji = "📶",
        subtitle = "Мобильные сети · Igareck",
        url = "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/BLACK_VLESS_RUS_mobile.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/igareck/vpn-configs-for-russia@main/BLACK_VLESS_RUS_mobile.txt"
    ),
    RU_BLACK_VLESS(
        title = "РФ VLESS",
        iconEmoji = "🇷🇺",
        subtitle = "Чёрный список · Igareck",
        url = "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/BLACK_VLESS_RUS.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/igareck/vpn-configs-for-russia@main/BLACK_VLESS_RUS.txt"
    ),
    RU_CIDR_CHECKED(
        title = "РФ CIDR",
        iconEmoji = "🛡️",
        subtitle = "Проверенные сети · Igareck",
        url = "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/WHITE-CIDR-RU-checked.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/igareck/vpn-configs-for-russia@main/WHITE-CIDR-RU-checked.txt"
    ),
    CLEAN_VLESS(
        title = "VLESS",
        iconEmoji = "⚡",
        subtitle = "Чистая база · kort0881",
        url = "https://raw.githubusercontent.com/kort0881/vpn-vless-configs-russia/main/data/githubmirror/clean/vless.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/kort0881/vpn-vless-configs-russia@main/data/githubmirror/clean/vless.txt"
    ),
    CLEAN_TROJAN(
        title = "Trojan",
        iconEmoji = "🐎",
        subtitle = "Чистая база · kort0881",
        url = "https://raw.githubusercontent.com/kort0881/vpn-vless-configs-russia/main/data/githubmirror/clean/trojan.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/kort0881/vpn-vless-configs-russia@main/data/githubmirror/clean/trojan.txt"
    ),
    CLEAN_HY2(
        title = "Hysteria 2",
        iconEmoji = "🚀",
        subtitle = "Чистая база · kort0881",
        url = "https://raw.githubusercontent.com/kort0881/vpn-vless-configs-russia/main/data/githubmirror/clean/hysteria2.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/kort0881/vpn-vless-configs-russia@main/data/githubmirror/clean/hysteria2.txt"
    ),
    RU_CIDR_ALL(
        title = "РФ CIDR ALL",
        iconEmoji = "🧱",
        subtitle = "Все белые сети · Igareck",
        url = "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/WHITE-CIDR-RU-all.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/igareck/vpn-configs-for-russia@main/WHITE-CIDR-RU-all.txt"
    ),
    CLEAN_VMESS(
        title = "VMess",
        iconEmoji = "📨",
        subtitle = "Чистая база · kort0881",
        url = "https://raw.githubusercontent.com/kort0881/vpn-vless-configs-russia/main/data/githubmirror/clean/vmess.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/kort0881/vpn-vless-configs-russia@main/data/githubmirror/clean/vmess.txt"
    ),
    CLEAN_TUIC(
        title = "TUIC",
        iconEmoji = "🌀",
        subtitle = "Чистая база · kort0881",
        url = "https://raw.githubusercontent.com/kort0881/vpn-vless-configs-russia/main/data/githubmirror/clean/tuic.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/kort0881/vpn-vless-configs-russia@main/data/githubmirror/clean/tuic.txt"
    ),
    CLEAN_HYSTERIA(
        title = "Hysteria",
        iconEmoji = "🌊",
        subtitle = "Чистая база · kort0881",
        url = "https://raw.githubusercontent.com/kort0881/vpn-vless-configs-russia/main/data/githubmirror/clean/hysteria.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/kort0881/vpn-vless-configs-russia@main/data/githubmirror/clean/hysteria.txt"
    ),
    ALIILAPRO_SERVER(
        title = "ALIILAPRO",
        iconEmoji = "🗂️",
        subtitle = "Большая база · ALIILAPRO",
        url = "https://raw.githubusercontent.com/ALIILAPRO/v2rayNG-Config/main/server.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/ALIILAPRO/v2rayNG-Config@main/server.txt"
    )
}
