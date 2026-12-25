# BunkerParser 1.4.0 — заметки к релизу

## Главное

- **Новые протоколы:** добавлены Hysteria (v1), TUIC и AnyTLS. Итого поддерживаются 8 протоколов: VLESS, VMess, Trojan, Shadowsocks, Hysteria, Hysteria2, TUIC, AnyTLS.
- **Новые форматы импорта:** одиночные URI и подписки Base64, HTML-страницы, Mihomo/Clash YAML, Xray JSON (`outbounds`), параметры в query-строке.
- **Транспорты и Reality:** tcp, ws, grpc, xhttp, httpupgrade, kcp, h2/http, quic; Reality с publicKey/shortId/fingerprint/spiderX и XHTTP extra.
- **ПК-версия:** отдельный Go-клиент в каталоге `desktop/` без внешних зависимостей. Локальный веб-интерфейс на `127.0.0.1:8787`, чёрно-красная тема, проверка TCP/TLS и опционально через внешний `xray`.

## Android

- Выбор движка Xray или Mihomo без автоматического fallback; размер пула проверки 2–12 потоков; настройки сохраняются локально в SharedPreferences.
- Закреплённый Xray принимает только поддерживаемые узлы; неподдерживаемые помечаются `skipped`, Shadowsocks исключён из проверки на обоих движках.
- Поиск по имени/хосту, фильтры по протоколу и стране, сортировка по качеству/задержке/имени/стране, счётчик «Показано X из Y».
- 12 облачных лент сворачиваются до 6 с кнопкой «Показать все».
- Cyber HUD показывает статус «ОТСЕЯНО» и строку пропущенных узлов.
- Экспорт учитывает отфильтрованный и отсортированный список.

## Desktop (Windows / Linux / macOS)

- Исполняемые файлы: `linux-amd64`, `linux-arm64`, `windows-amd64.exe`, `windows-arm64.exe`, `darwin-amd64`, `darwin-arm64`.
- Запуск: `bunkerparser-<os>-<arch>`. Флаги: `-listen 127.0.0.1:8787`, `-no-open`, `-version`.
- Импорт: URI/Base64/HTML/YAML/JSON, 12 облачных лент с зеркалом jsDelivr.
- Проверка: встроенный TCP/TLS fallback или режим `xray` (нужен `xray` в PATH либо путь в настройках; проверка идёт через локальный SOCKS5 и HTTP-запросы к сервисам).
- Экспорт: MIX, ЧС, БС, base64 и plain с переименованием живых узлов; фоновые задания с прогрессом и остановкой.
- Опционально: `xray.exe` рядом с бинарником Windows подхватывается автоматически.

## Ограничения

- Xray-режим Desktop требует внешний бинарник `xray`; без него возвращается понятная ошибка.
- Shadowsocks намеренно исключён из проверки.
- Hysteria2 с obfs, Hysteria v1, TUIC и AnyTLS не проверяются через Xray и помечаются `skipped`; Mihomo поддерживает все 8 протоколов.

## Сборка

- Android: `./gradlew testDebugUnitTest` и сборка APK через CI (нативные AAR `libv2ray` и `libmihomo-android` в репозиторий не входят).
- Desktop: `cd desktop && go test ./... && go vet ./... && go build -trimpath -ldflags="-s -w" .`
