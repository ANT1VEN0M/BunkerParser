# BUNKER PARSER v1.3.3 ⚡

<p align="center">
  <b>Кибернетический автономный парсер и чекер прокси/нод для Android</b><br>
  <i>Забудь про Termux и консольные скрипты — теперь всё в нативном приложении Jetpack Compose.</i>
</p>

---

## ⚡ Особенности

- 🏅 **Оценка качества 0–100:** карточка показывает число проверенных сервисов и измеренный пинг; сортировка учитывает покрытие сервисов и задержку. Балл относится только к текущему запуску и не обещает постоянную доступность.
- 🚀 **100% Standalone на Android**: Не требует Termux, Python, root-прав или сторонних утилит. Всё работает прямо в телефоне.
- 🎯 **3 Режима работы**:
  - **⚡ МИКС (`BLWL_MIX.txt`)**: Проверка четырёх сервисов (**YouTube + Telegram + ChatGPT + Gemini**); режим 4/4 включается отдельно. HTTP 204 — только базовая проверка, он не засчитывается как сервис.
  - **🖤 ЧЕРНЫЙ СПИСОК (`BLACK_LIST.txt`)**: Отбор узлов для обхода блокировок РКН и зарубежных сервисов.
  - **🤍 БЕЛЫЙ СПИСОК (`WHITE_LIST.txt`)**: Формирование чистых списков под мобильные белые списки операторов и работу внутри РФ.
- 🌐 **Встроенная GeoIP база (250 стран)**: Автоматическое определение названия страны на русском языке и красивый флаг (эмодзи) без задержек.
- 🧩 **Импорт Mihomo YAML:** извлекаются VLESS, VMess, Trojan, Shadowsocks и базовые Hysteria2 (`password`/`auth`, SNI); варианты с Salamander obfuscation пропускаются, чтобы не создавать заведомо нерабочие конфигурации.
- ⚡ **Два независимых движка проверки**: Xray проверяет первым; если он не подтверждает целевые сервисы, узел повторно проверяется нативным Mihomo Core. Mihomo встроен в APK как Android native library.
- 📊 **Cyber HUD Мониторинг**: Живой неоновый дашборд со спидометром (нод/сек), счётчиками живых 🟢 и мёртвых 🔴 узлов, и динамическим прогресс-баром.
- 💾 **Мгновенный экспорт**: Экспорт готовой подписки с официальными профилями и заголовками Бункера в папку `Downloads`, в буфер обмена или через системное меню «Поделиться».
- 🎨 **Киберпанк интерфейс**: Чёрная тема с фирменной палитрой Бункера (Obsidian Black `#090909`, Signal Red `#DC2626`, White).

---

## 🔐 Подпись APK и переход на новый ключ

Ключ подписи хранится только в GitHub Actions Secrets и не включается в репозиторий. Из-за ротации ключа после компрометации предыдущего ключа установка новой версии поверх старой может быть невозможна: перед установкой новой сборки удалите прежнюю версию приложения. Сохраните нужные данные приложения заранее.

Для релизной сборки в настройках репозитория должны быть заданы Secrets:
- `BUNKER_PARSER_KEYSTORE_BASE64`
- `BUNKER_PARSER_STORE_PASSWORD`
- `BUNKER_PARSER_KEY_ALIAS`
- `BUNKER_PARSER_KEY_PASSWORD`

Релиз запускается только по тегу `v*` или вручную через Actions. Обычный push в `main` не публикует APK.

## ☁️ Облако Бункера — публичные подписки GitHub

Встроенный каталог заменён на актуальные публичные подборки автора **[igareck](https://github.com/igareck/vpn-configs-for-russia)**. Приложение загружает исходный TXT напрямую с GitHub, при недоступности GitHub использует CDN-зеркало jsDelivr, затем самостоятельно разбирает конфигурации и проверяет узлы.

| Подписка в приложении | Что загружается | Оригинальный файл |
| --- | --- | --- |
| ⚡ ТОП-150 | Компактная мобильная VLESS-подборка | [BLACK_VLESS_RUS_mobile.txt](https://github.com/igareck/vpn-configs-for-russia/blob/main/BLACK_VLESS_RUS_mobile.txt) |
| 🌐 VLESS Full | Полный список VLESS из чёрного списка | [BLACK_VLESS_RUS.txt](https://github.com/igareck/vpn-configs-for-russia/blob/main/BLACK_VLESS_RUS.txt) |
| 🤍 БС Mobile | Мобильная VLESS/Reality-подборка для белых списков | [Vless-Reality-White-Lists-Rus-Mobile.txt](https://github.com/igareck/vpn-configs-for-russia/blob/main/Vless-Reality-White-Lists-Rus-Mobile.txt) |
| 🛡️ БС CIDR | Проверенная компактная CIDR-подборка | [WHITE-CIDR-RU-checked.txt](https://github.com/igareck/vpn-configs-for-russia/blob/main/WHITE-CIDR-RU-checked.txt) |

**Автор и первоисточник:** [igareck / vpn-configs-for-russia](https://github.com/igareck/vpn-configs-for-russia). Конфигурации и доступность узлов контролирует автор источника; Бункер не присваивает себе авторство и выполняет собственную проверку после загрузки. Бесплатные публичные узлы могут быстро переставать работать — результат проверки не является гарантией постоянной доступности.

---

## 📥 Установка и Скачивание

Готовый APK файл собирается автоматически через GitHub Actions при каждом релизе.
Скачать последнюю версию можно в разделе **[Releases](../../releases)**.

---

## 🛠 Стек технологий

- **Прокси-ядра**: Xray Core + Mihomo Core (native Android AAR)
- **Проверка Mihomo**: отдельный профиль со списком узлов и нативный URLTest каждого proxy adapter


- **Язык**: Kotlin 2.4+
- **UI**: Jetpack Compose + Material 3
- **Сеть**: OkHttp 5.5 + сокеты TCP/TLS
- **Асинхронность**: Kotlin Coroutines & Flow
- **Минимальная версия Android**: Android 8.0 (API 26+)
- **Целевая версия Android**: Android 17 (API 37)

---

- 🚀 **OnPulse (Android v0.6.1):** [отдельный VPN-клиент на Xray](https://github.com/ANT1VEN0M/OnPulse) — [APK](https://github.com/ANT1VEN0M/OnPulse/releases/download/v0.6.1/OnPulse.apk).
## 📱 Ресурсы экосистемы Бункера Кота

- 💬 **Чат сообщества**: [t.me/BUNKER_K0TA](https://t.me/BUNKER_K0TA)
- 🌐 **Официальный портал Бункера**: [ant1ven0m.github.io/Bunker-Auto-Engine](https://ant1ven0m.github.io/Bunker-Auto-Engine/)
- 💻 **BunkerVPN для Windows PC (v1.0.18)**: [Репозиторий Windows](https://github.com/ANT1VEN0M/BunkerVPN-Windows)
- 📱 **BunkerVPN для Android (v1.4.10)**: [Репозиторий Android](https://github.com/ANT1VEN0M/BunkerVPN)
- 📡 **Bunker URL Test для Android (v1.1.4 Universal)**: [Репозиторий Bunker-Url-Test](https://github.com/ANT1VEN0M/Bunker-Url-Test)
- 🔌 **Фирменные плагины Telegram**: [Bunker Neon Loader v1.3.1 & Chat Translator v1.2.7](https://github.com/ANT1VEN0M/Bunker-Auto-Engine/tree/main/plugins)
- 👑 **Создатель / Поддержка**: [@k0tlux](https://t.me/k0tlux)
- 💳 **Поддержать проект (Донат)**: [Ozon Банк](https://finance.ozon.ru/apps/sbp/ozonbankpay/01a1daa7-59df-7009-9fee-796763044ce6)

---

## ⚡ Взаимопиар и Реклама | Открыт к сотрудничеству
- 🤝 **Взаимопиар:** условия обсуждаются индивидуально
- 💰 **Прайс на рекламу в «Бункере Кота»:**
  - ▫️ 1 рекламный пост — **50 ₽**
  - ▫️ 2 рекламных поста — **80 ₽**
  - ▫️ 3 рекламных поста — **120 ₽**
  - ▫️ Закреп на 24 часа — **+30 ₽**
- 📩 **По вопросам рекламы и сотрудничества:** [@k0tlux](https://t.me/k0tlux)


### Повторная проверка Mihomo

Если Xray не набрал заданное количество целевых сервисов, узел дополнительно проверяется нативным Mihomo Core. Результаты обоих движков объединяются по доступным сервисам.
