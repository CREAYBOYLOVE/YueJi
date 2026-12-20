package com.xifei.cycle.data.backup

import com.xifei.cycle.data.local.CycleRecordEntity
import com.xifei.cycle.data.local.DailyLogEntity
import com.xifei.cycle.data.local.ReminderConfigEntity
import com.xifei.cycle.domain.CycleRules
import com.xifei.cycle.domain.DailyLogRules
import com.xifei.cycle.domain.ReminderRules
import com.xifei.cycle.domain.model.FlowLevel
import com.xifei.cycle.domain.model.MoodLevel
import com.xifei.cycle.domain.model.PainLevel
import com.xifei.cycle.domain.model.ReminderType
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** 载荷的内部形态。三张表的行直接使用持久化实体，避免多一层领域映射带来的字段漂移。 */
internal data class BackupPayload(
    val schemaVersion: Int,
    val exportedAtEpochMillis: Long,
    val cycleRecords: List<CycleRecordEntity>,
    val dailyLogs: List<DailyLogEntity>,
    val reminderConfigs: List<ReminderConfigEntity>,
)

/** [skippedInvalid] = 字段校验未通过而被跳过的行数（循环内不抛异常、不中断）。 */
internal data class DecodedBackup(
    val payload: BackupPayload,
    val skippedInvalid: Int,
)

internal class CorruptedJsonException : Exception()
internal class InvalidBackupFormatException : Exception()

/**
 * 密文载荷的 JSON 编解码。用内置的 `org.json`，不新增依赖。
 *
 * ## 解码的两级容错（关键）
 * - **结构级**：根节点 / `_schema` / 三个数组 / `exported_at_epoch_millis` 有问题 →
 *   抛 [CorruptedJsonException] 或 [InvalidBackupFormatException]，整份文件不可用；
 * - **行级**：单行的未知枚举、越界日期、非法数值 → 跳过这一行并计数，**不抛异常**，
 *   其余行照常导入。这是「一条脏数据不能毁掉整份备份」的边界。
 */
internal object BackupJsonCodec {

    fun encode(payload: BackupPayload): ByteArray {
        val root = JSONObject()
        root.put("_schema", payload.schemaVersion)
        root.put("exported_at_epoch_millis", payload.exportedAtEpochMillis)
        root.put("cycle_count", payload.cycleRecords.size)
        root.put("daily_log_count", payload.dailyLogs.size)
        root.put("reminder_config_count", payload.reminderConfigs.size)

        val cycles = JSONArray()
        payload.cycleRecords.forEach { row ->
            cycles.put(
                JSONObject()
                    .put("start_epoch_day", row.startEpochDay)
                    .put("end_epoch_day", row.endEpochDay),
            )
        }
        root.put("cycle_records", cycles)

        val logs = JSONArray()
        payload.dailyLogs.forEach { row ->
            logs.put(
                JSONObject()
                    .put("date_epoch_day", row.logDateEpochDay)
                    .put("flow", row.flow)
                    .put("pain", row.pain)
                    .put("mood", row.mood)
                    .put("sleep_minutes", row.sleepMinutes)
                    .put("note", row.note)
                    .put("updated_at_epoch_millis", row.updatedAtEpochMillis),
            )
        }
        root.put("daily_logs", logs)

        val reminders = JSONArray()
        payload.reminderConfigs.forEach { row ->
            reminders.put(
                JSONObject()
                    .put("type", row.type)
                    .put("enabled", row.enabled)
                    .put("advance_days", row.advanceDays)
                    .put("hour", row.hour)
                    .put("minute", row.minute)
                    .put("updated_at_epoch_millis", row.updatedAtEpochMillis),
            )
        }
        root.put("reminder_configs", reminders)

        return root.toString().toByteArray(Charsets.UTF_8)
    }

    /**
     * @param todayEpochDay 用于拒绝未来日期，与领域校验器口径一致（不允许记录未来）。
     */
    fun decode(bytes: ByteArray, todayEpochDay: Int): DecodedBackup {
        val root = try {
            JSONObject(String(bytes, Charsets.UTF_8))
        } catch (e: JSONException) {
            throw CorruptedJsonException()
        } catch (e: IllegalArgumentException) {
            throw CorruptedJsonException()
        }

        val schema = try {
            root.getInt("_schema")
        } catch (e: JSONException) {
            throw InvalidBackupFormatException()
        }
        if (schema != BackupCrypto.SCHEMA_VERSION) throw InvalidBackupFormatException()

        val exportedAt = try {
            root.getLong("exported_at_epoch_millis")
        } catch (e: JSONException) {
            throw InvalidBackupFormatException()
        }
        if (exportedAt < 0L) throw InvalidBackupFormatException()

        val cycleRows = root.optJSONArray("cycle_records") ?: throw InvalidBackupFormatException()
        val logRows = root.optJSONArray("daily_logs") ?: throw InvalidBackupFormatException()
        val reminderRows = root.optJSONArray("reminder_configs") ?: throw InvalidBackupFormatException()

        var skipped = 0

        val cycles = buildList {
            for (i in 0 until cycleRows.length()) {
                val row = cycleRows.optJSONObject(i)?.let { parseCycle(it, todayEpochDay) }
                if (row == null) skipped++ else add(row)
            }
        }
        val logs = buildList {
            for (i in 0 until logRows.length()) {
                val row = logRows.optJSONObject(i)?.let { parseDailyLog(it, todayEpochDay) }
                if (row == null) skipped++ else add(row)
            }
        }
        val reminders = buildList {
            for (i in 0 until reminderRows.length()) {
                val row = reminderRows.optJSONObject(i)?.let(::parseReminder)
                if (row == null) skipped++ else add(row)
            }
        }

        return DecodedBackup(
            payload = BackupPayload(
                schemaVersion = schema,
                exportedAtEpochMillis = exportedAt,
                cycleRecords = cycles,
                dailyLogs = logs,
                reminderConfigs = reminders,
            ),
            skippedInvalid = skipped,
        )
    }

    /** 单行字段非法。只在本文件内部用异常做「跳过本行」的控制流，绝不外泄。 */
    private class InvalidRow : Exception()

    private fun parseCycle(obj: JSONObject, todayEpochDay: Int): CycleRecordEntity? = try {
        val start = obj.requiredLong("start_epoch_day")
        val end = obj.requiredLong("end_epoch_day")
        if (!validEpochDay(start, todayEpochDay) || !validEpochDay(end, todayEpochDay)) throw InvalidRow()
        val duration = end - start + 1
        if (
            start > end ||
            duration < CycleRules.Default.minRecordedPeriodDays ||
            duration > CycleRules.Default.maxRecordedPeriodDays
        ) {
            throw InvalidRow()
        }
        CycleRecordEntity(id = 0L, startEpochDay = start, endEpochDay = end)
    } catch (e: InvalidRow) {
        null
    }

    private fun parseDailyLog(obj: JSONObject, todayEpochDay: Int): DailyLogEntity? = try {
        val day = obj.requiredLong("date_epoch_day")
        if (!validEpochDay(day, todayEpochDay)) throw InvalidRow()

        val flow = obj.optionalEnum("flow", FlowLevel.entries)
        val pain = obj.optionalEnum("pain", PainLevel.entries)
        val mood = obj.optionalEnum("mood", MoodLevel.entries)

        val sleep = obj.optionalInt("sleep_minutes")
        if (sleep != null && sleep !in DailyLogRules.minSleepMinutes..DailyLogRules.maxSleepMinutes) {
            throw InvalidRow()
        }

        val note = obj.optionalString("note")
        if (note != null && note.trim().length > DailyLogRules.maxNoteLength) throw InvalidRow()

        val updatedAt = obj.optionalLong("updated_at_epoch_millis") ?: 0L
        if (updatedAt < 0L) throw InvalidRow()

        DailyLogEntity(
            logDateEpochDay = day,
            flow = flow?.name,
            pain = pain?.name,
            mood = mood?.name,
            sleepMinutes = sleep,
            note = note,
            updatedAtEpochMillis = updatedAt,
        )
    } catch (e: InvalidRow) {
        null
    }

    private fun parseReminder(obj: JSONObject): ReminderConfigEntity? = try {
        val typeName = obj.requiredString("type")
        val type = ReminderType.entries.firstOrNull { it.name == typeName } ?: throw InvalidRow()
        val enabled = obj.requiredBoolean("enabled")
        val advanceDays = obj.requiredInt("advance_days")
        val hour = obj.requiredInt("hour")
        val minute = obj.requiredInt("minute")
        if (advanceDays !in ReminderRules.minAdvanceDays..ReminderRules.maxAdvanceDays) throw InvalidRow()
        if (hour !in 0..23 || minute !in 0..59) throw InvalidRow()

        val updatedAt = obj.optionalLong("updated_at_epoch_millis") ?: 0L
        if (updatedAt < 0L) throw InvalidRow()

        ReminderConfigEntity(
            type = type.name,
            enabled = enabled,
            advanceDays = advanceDays,
            hour = hour,
            minute = minute,
            updatedAtEpochMillis = updatedAt,
        )
    } catch (e: InvalidRow) {
        null
    }

    /**
     * epoch day 必须是 Int 可表示的范围：两处 `toDomain()` 都做了 `Long.toInt()` 强转，
     * 超出范围会被静默截断成另一天 —— 那是数据损坏，必须在入库前挡住。
     * 同时拒绝未来日期（与 RecordValidator / DefaultDailyLogValidator 同口径）。
     */
    private fun validEpochDay(day: Long, todayEpochDay: Int): Boolean =
        day in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() && day <= todayEpochDay.toLong()

    private fun JSONObject.requiredLong(key: String): Long = when (val value = opt(key)) {
        is Int -> value.toLong()
        is Long -> value
        else -> throw InvalidRow()
    }

    private fun JSONObject.optionalLong(key: String): Long? {
        if (isNull(key)) return null
        return when (val value = opt(key)) {
            is Int -> value.toLong()
            is Long -> value
            else -> throw InvalidRow()
        }
    }

    private fun JSONObject.requiredInt(key: String): Int = when (val value = opt(key)) {
        is Int -> value
        is Long -> if (value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) value.toInt() else throw InvalidRow()
        else -> throw InvalidRow()
    }

    private fun JSONObject.optionalInt(key: String): Int? {
        if (isNull(key)) return null
        return when (val value = opt(key)) {
            is Int -> value
            is Long -> if (value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) value.toInt() else throw InvalidRow()
            else -> throw InvalidRow()
        }
    }

    private fun JSONObject.requiredString(key: String): String =
        opt(key) as? String ?: throw InvalidRow()

    private fun JSONObject.optionalString(key: String): String? {
        if (isNull(key)) return null
        return opt(key) as? String ?: throw InvalidRow()
    }

    private fun JSONObject.requiredBoolean(key: String): Boolean =
        opt(key) as? Boolean ?: throw InvalidRow()

    /** 未知枚举名 → 整行跳过（不降级为 null，与库里历史数据的容错策略有意不同）。 */
    private fun <T : Enum<T>> JSONObject.optionalEnum(key: String, entries: List<T>): T? {
        val name = optionalString(key) ?: return null
        return entries.firstOrNull { it.name == name } ?: throw InvalidRow()
    }
}
