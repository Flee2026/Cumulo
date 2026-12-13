package cumulo.data

/**
 * Splits migration scripts without splitting quoted values, comments, or trigger bodies.
 */
internal fun splitSqlStatements(sql: String): List<String> {
    val out = ArrayList<String>()
    val statement = StringBuilder()
    var i = 0
    var inSingle = false
    var inDouble = false
    var inLineComment = false
    var inBlockComment = false
    while (i < sql.length) {
        val c = sql[i]
        val next = sql.getOrElse(i + 1) { '\u0000' }

        if (inBlockComment) {
            statement.append(c)
            if (c == '*' && next == '/') {
                inBlockComment = false
                i += 2
                continue
            }
            i++
            continue
        }

        if (inLineComment) {
            if (c == '\n' || c == '\r') {
                inLineComment = false
                statement.append(c)
            }
            i++
            continue
        }

        if (inSingle) {
            statement.append(c)
            if (c == '\'') {
                if (next == '\'') {
                    statement.append(next)
                    i += 2
                    continue
                }
                inSingle = false
            }
            i++
            continue
        }

        if (inDouble) {
            statement.append(c)
            if (c == '"') inDouble = false
            i++
            continue
        }

        when {
            c == '-' && next == '-' -> {
                inLineComment = true
                i += 2
                continue
            }
            c == '/' && next == '*' -> {
                inBlockComment = true
                statement.append(c)
                i += 2
                continue
            }
            c == '\'' -> {
                inSingle = true
                statement.append(c)
            }
            c == '"' -> {
                inDouble = true
                statement.append(c)
            }
            c == ';' -> {
                val sqlStatement = statement.toString().trimStart()
                val isTrigger = sqlStatement.startsWith("CREATE TRIGGER", ignoreCase = true)
                val triggerBodyContinues = isTrigger &&
                    !Regex("""\bEND\s*$""", RegexOption.IGNORE_CASE).containsMatchIn(sqlStatement)
                if (triggerBodyContinues) {
                    statement.append(c)
                } else {
                    out += statement.toString()
                    statement.setLength(0)
                }
            }
            else -> statement.append(c)
        }
        i++
    }

    if (statement.isNotBlank()) out += statement.toString()
    return out.map(String::trim)
}
