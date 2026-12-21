package skillbench.proxy.api

internal fun logGuide(columns: Int): String = buildString {
    val width = columns.coerceIn(40, 100)
    val paired = width >= 80

    fun section(title: String, vararg fields: Pair<String, String>) {
        appendLine()
        appendLine("── $title ".padEnd(width, '─'))
        val nameWidth = fields.maxOf { it.first.length } + 2
        for ((index, field) in fields.withIndex()) {
            val (name, description) = field
            val cell = name.padEnd(nameWidth) + description
            if (paired && index % 2 == 0 && index < fields.lastIndex) {
                append(cell.padEnd(width / 2 - 2))
                append(" │ ")
            } else {
                appendLine(cell)
            }
        }
    }

    appendLine("[proxy] Памятка по логам")
    section("Запуск",
        "Codex CLI" to "Исполняемый файл", "CODEX_HOME" to "Профиль Codex",
        "API" to "Контракт", "backend" to "Режим запуска Codex",
        "timeout" to "Лимит времени", "reasoning" to "Уровень рассуждений",
        "isolated" to "Отдельный профиль прокси",
    )
    section("Сессия и тред",
        "session" to "Сессия харнесса", "thread" to "Тред Codex",
        "context" to "Хеш конфигурации", "request_id" to "ID запроса и ответа",
        "NEW" to "Создан", "REUSED" to "Продолжен",
        "RESTORED" to "Восстановлен с диска", "ISOLATED" to "Временный",
    )
    section("→ REQUEST · запрос",
        "Источник" to "Харнесс или маршрут", "Модель" to "ID модели Codex",
        "tools" to "Доступно инструментов", "Prompt" to "Фрагмент запроса",
        "since" to "ID прошлого запроса", "changed" to "Что изменилось",
        "messages" to "Число сообщений", "received" to "Получено от харнесса",
        "skipped" to "Уже в треде", "sent" to "Отправлено в Codex",
    )
    section("← RESPONSE · ответ",
        "Статус" to "Код и описание", "Время" to "Длительность в мс",
        "calls" to "Вызовы инструментов", "text" to "Фрагмент ответа",
        "tokens" to "Всего токенов", "in" to "Входные токены",
        "out" to "Выходные токены", "cached" to "Из кеша, входят в in",
        "reasoning_tokens" to "Из out на рассуждения",
    )
    section("События и ошибки",
        "COMPACTION" to "Сжатие контекста", "turn" to "ID хода",
        "TIMEOUT" to "Время истекло", "ERROR" to "Ошибка",
        "reason" to "Причина ошибки", "exit_code" to "Код выхода процесса",
    )
    section("DEBUG · дополнительные поля",
        "route" to "Маршрут", "stream" to "Потоковый ответ",
        "inputChars" to "Символов на входе", "instructions" to "Инструкции",
        "history" to "История сообщений", "sent" to "Отправленная часть",
        "response" to "Полный ответ",
    )
    append("─".repeat(width))
}
