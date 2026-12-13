package com.bunker.parser.model

/**
 * Public Russian-focused VPN subscriptions maintained by their original GitHub authors.
 * The app imports plain URI lists and performs its own checks before export.
 */
enum class BunkerCloudFeed(
    val title: String,
    val iconEmoji: String,
    val subtitle: String,
    val url: String,
    val mirrorUrl: String
) {
    BLACK_TOP_150(
        title = "ТОП-150",
        iconEmoji = "⚡",
        subtitle = "GitHub · @igareck",
        url = "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/BLACK_VLESS_RUS_mobile.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/igareck/vpn-configs-for-russia@main/BLACK_VLESS_RUS_mobile.txt"
    ),
    BLACK_VLESS_FULL(
        title = "VLESS Full",
        iconEmoji = "🌐",
        subtitle = "GitHub · @igareck",
        url = "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/BLACK_VLESS_RUS.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/igareck/vpn-configs-for-russia@main/BLACK_VLESS_RUS.txt"
    ),
    WHITE_MOBILE(
        title = "БС Mobile",
        iconEmoji = "🤍",
        subtitle = "GitHub · @igareck",
        url = "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/Vless-Reality-White-Lists-Rus-Mobile.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/igareck/vpn-configs-for-russia@main/Vless-Reality-White-Lists-Rus-Mobile.txt"
    ),
    WHITE_CIDR_CHECKED(
        title = "БС CIDR",
        iconEmoji = "🛡️",
        subtitle = "GitHub · @igareck",
        url = "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/WHITE-CIDR-RU-checked.txt",
        mirrorUrl = "https://cdn.jsdelivr.net/gh/igareck/vpn-configs-for-russia@main/WHITE-CIDR-RU-checked.txt"
    )
}
