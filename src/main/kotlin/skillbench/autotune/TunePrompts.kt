package skillbench.autotune

import skillbench.dataset.Dataset
import skillbench.judge.CaseScore

// Reference size for SKILL.md for the tuner; exceeding it signals that the tuner is patching over problems.
internal const val SKILL_LINES_GUIDELINE = 80

// Tuner prompt: current SKILL.md + analysis of problematic cases + editing rules.
internal fun tunePrompt(currentSkill: String, failing: List<CaseScore>, dataset: Dataset): String =
    buildString {
        appendLine("Ты — инженер, улучшающий инструкцию навыка (SKILL.md) для AI-агента.")
        appendLine("Скилл прогнали на тест-кейсах, часть отработала плохо. Составь новую версию SKILL.md,")
        appendLine("чтобы скилл проходил кейсы, НЕ ломая уже успешные и НЕ хардкодя ответы под кейсы.")
        appendLine()
        appendLine("ВАЖНО: НЕ редактируй и не создавай файлы, не используй инструменты и не проси")
        appendLine("подтверждений — просто верни новый текст SKILL.md в своём ответе,")
        appendLine("сохранение файла выполнит вызывающая программа.")
        appendLine()
        appendLine("## Текущий SKILL.md")
        appendLine(currentSkill)
        appendLine()
        appendLine("## Проблемные кейсы (что пошло не так)")
        failing.forEach { case ->
            val eval = dataset.evals.firstOrNull { it.id == case.caseId }
            appendLine("- case#${case.caseId} (${case.key}), score=${case.score}")
            eval?.let {
                appendLine("  запрос: ${it.prompt}")
                if (it.files.isNotEmpty()) {
                    appendLine("  файлы кейса: ${it.files.joinToString(", ") { f -> f.displayName() }}")
                }
                it.expectedOutput?.let { expected -> appendLine("  ожидалось: $expected") }
                if (it.assertions.isNotEmpty()) appendLine("  assertions: ${it.assertions.joinToString(" | ") { a -> a.render() }}")
                if (it.failIf.isNotEmpty()) appendLine("  fail_if: ${it.failIf.joinToString(" | ") { a -> a.render() }}")
            }
            appendLine("  ответ скилла: ${case.answer.take(400)}")
            case.verdict?.error?.let { appendLine("  провал: $it") }
            case.verdict?.reasoning?.let { appendLine("  разбор судьи: $it") }
        }
        appendLine()
        appendLine("## Правила")
        appendLine("- Обобщай: пиши правило, а не заплатку под конкретный вход.")
        appendLine("- Не ломай успешные кейсы.")
        appendLine("- Сохрани YAML-frontmatter (--- name/description ---) в начале файла.")
        appendLine("- Ничего не записывай на диск — новый SKILL.md должен быть телом твоего ответа.")
        appendLine("- Держи файл КОМПАКТНЫМ (ориентир — до $SKILL_LINES_GUIDELINE строк): правь и уплотняй")
        appendLine("  существующие разделы вместо добавления новых, объединяй пересекающиеся правила,")
        appendLine("  удаляй дублирующие формулировки. Не добавляй раздел под каждый проваленный кейс.")
        appendLine()
        appendLine("Верни ТОЛЬКО новое содержимое SKILL.md целиком, без пояснений и без markdown-обёртки.")
    }
