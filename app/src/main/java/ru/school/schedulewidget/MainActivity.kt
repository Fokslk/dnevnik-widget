package ru.school.schedulewidget

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.school.schedulewidget.databinding.ActivityMainBinding
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val store by lazy { ScheduleStore(this) }
    private val client = NetSchoolClient()

    private var selectedSchoolId = 0L
    private var selectedSchoolName = ""
    private var selectedSchoolHost = ""
    private var busy = false
    private var themeBinding = false

    private val loginLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val session = store.loadMobileSession()
            binding.passwordSection.visibility = View.GONE
            binding.refreshButton.visibility = View.VISIBLE
            showStatus(getString(R.string.connected_as, session?.studentName ?: "ученик"))
            waitForSync()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        loadSavedConfig()
        renderSnapshot()

        binding.searchSchoolButton.setOnClickListener { searchSchools() }
        binding.syncButton.setOnClickListener { saveAndSync() }
        binding.gosuslugiButton.setOnClickListener { startGosuslugiLogin() }
        binding.refreshButton.setOnClickListener { refreshNow() }
        binding.passwordToggle.setOnClickListener { togglePasswordSection() }
        setupThemePicker()
    }

    override fun onResume() {
        super.onResume()
        if (busy) return
        renderSnapshot()
        val error = store.loadError()
        val session = store.loadMobileSession()
        val snapshot = store.loadSnapshot()
        when {
            error != null && (session != null || snapshot != null) ->
                showStatus(getString(R.string.status_error, error), isError = true)
            session != null ->
                showStatus(getString(R.string.connected_as, session.studentName))
            else ->
                showStatus(getString(R.string.status_not_configured))
        }
    }

    private fun loadSavedConfig() {
        val mobile = store.loadMobileSession()
        val config = store.loadConfig()
        val host = mobile?.host ?: config?.host
        if (host != null) binding.hostInput.setText(host)

        if (mobile != null) {
            binding.refreshButton.visibility = View.VISIBLE
            showStatus(getString(R.string.connected_as, mobile.studentName))
        }

        if (config != null) {
            binding.schoolInput.setText(config.schoolName)
            binding.loginInput.setText(config.login)
            binding.passwordInput.setText(config.password)
            selectedSchoolId = config.schoolId
            selectedSchoolName = config.schoolName
            selectedSchoolHost = config.host
        }
    }

    private fun startGosuslugiLogin() {
        if (busy) return
        val host = readHost() ?: return
        loginLauncher.launch(
            Intent(this, GosuslugiLoginActivity::class.java)
                .putExtra(GosuslugiLoginActivity.EXTRA_HOST, host)
        )
    }

    private fun refreshNow() {
        if (busy) return
        if (!store.hasSession()) {
            showStatus(getString(R.string.status_not_configured), isError = true)
            return
        }
        store.setRefreshing(true)
        ScheduleWidgetProvider.updateAll(this)
        SyncWorker.enqueueNow(this)
        showStatus(getString(R.string.status_syncing))
        waitForSync()
    }

    private fun waitForSync() {
        if (busy) return
        setBusy(true)
        lifecycleScope.launch {
            repeat(90) {
                delay(1000)
                if (!store.isRefreshing()) {
                    setBusy(false)
                    renderSnapshot()
                    val error = store.loadError()
                    if (error != null) {
                        showStatus(getString(R.string.status_error, error), isError = true)
                    } else {
                        showStatus(getString(R.string.status_ok))
                    }
                    return@launch
                }
            }
            setBusy(false)
            renderSnapshot()
        }
    }

    private fun setupThemePicker() {
        val ids = mapOf(
            R.id.themeDark to WidgetTheme.DARK,
            R.id.themeLight to WidgetTheme.LIGHT,
            R.id.themeBlue to WidgetTheme.BLUE,
            R.id.themeGreen to WidgetTheme.GREEN,
            R.id.themePurple to WidgetTheme.PURPLE,
            R.id.themeOrange to WidgetTheme.ORANGE,
            R.id.themeGlass to WidgetTheme.GLASS
        )
        val current = store.loadTheme()
        val checkedId = ids.entries.firstOrNull { it.value == current }?.key
        themeBinding = true
        if (checkedId != null) binding.themeGroup.check(checkedId)
        binding.themeLabel.setText(current.titleRes)
        themeBinding = false

        binding.themeGroup.setOnCheckedChangeListener { _, id ->
            if (themeBinding) return@setOnCheckedChangeListener
            val theme = ids[id] ?: return@setOnCheckedChangeListener
            store.saveTheme(theme)
            binding.themeLabel.setText(theme.titleRes)
            ScheduleWidgetProvider.updateAll(this)
            showStatus(getString(R.string.theme_saved, getString(theme.titleRes)))
        }
    }

    private fun togglePasswordSection() {
        val visible = binding.passwordSection.visibility == View.VISIBLE
        binding.passwordSection.visibility = if (visible) View.GONE else View.VISIBLE
        binding.passwordToggle.setText(
            if (visible) R.string.login_password_toggle else R.string.login_password_hide
        )
    }

    private fun searchSchools() {
        if (busy) return
        val host = readHost() ?: return
        val query = binding.schoolInput.text?.toString()?.trim().orEmpty()
        if (query.isBlank()) {
            showStatus("Введите часть названия школы.", isError = true)
            binding.schoolInput.requestFocus()
            return
        }

        setBusy(true)
        showStatus("Ищем школу…")
        lifecycleScope.launch {
            runCatching { client.searchSchools(host, query) }
                .onSuccess { schools ->
                    setBusy(false)
                    if (schools.isEmpty()) {
                        showStatus(getString(R.string.school_search_none), isError = true)
                    } else {
                        showSchoolDialog(schools, host)
                    }
                }
                .onFailure { error ->
                    setBusy(false)
                    showStatus(
                        getString(
                            R.string.school_search_error,
                            Errors.message(error)
                        ),
                        isError = true
                    )
                }
        }
    }

    private fun showSchoolDialog(schools: List<School>, host: String) {
        val labels = schools.map { school ->
            if (school.address.isBlank()) school.shortName
            else "${school.shortName} — ${school.address}"
        }.toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.school_search_title)
            .setItems(labels) { _, which ->
                val school = schools[which]
                selectedSchoolId = school.id
                selectedSchoolName = school.shortName
                selectedSchoolHost = host
                binding.schoolInput.setText(school.shortName)
                showStatus("Школа выбрана. Введите логин и пароль и нажмите «Сохранить и обновить».")
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun saveAndSync() {
        if (busy) return
        val host = readHost() ?: return
        val schoolName = binding.schoolInput.text?.toString()?.trim().orEmpty()
        val login = binding.loginInput.text?.toString()?.trim().orEmpty()
        val password = binding.passwordInput.text?.toString().orEmpty()

        if (schoolName.isBlank() || login.isBlank() || password.isBlank()) {
            showStatus(getString(R.string.fill_fields), isError = true)
            return
        }
        if (selectedSchoolId == 0L || schoolName != selectedSchoolName || host != selectedSchoolHost) {
            showStatus(
                "Выберите школу через кнопку «Найти» и нажмите на неё в списке.",
                isError = true
            )
            return
        }

        val config = DiaryConfig(
            host = host,
            schoolId = selectedSchoolId,
            schoolName = selectedSchoolName,
            login = login,
            password = password
        )
        try {
            store.saveConfig(config)
        } catch (error: Exception) {
            showStatus(
                getString(
                    R.string.status_error,
                    "не удалось сохранить пароль: ${error.message ?: "ошибка Keystore"}"
                ),
                isError = true
            )
            return
        }
        store.saveError(null)
        binding.refreshButton.visibility = View.GONE
        store.setRefreshing(true)
        ScheduleWidgetProvider.updateAll(this)
        SyncWorker.schedulePeriodic(this)

        setBusy(true)
        showStatus(getString(R.string.status_syncing))
        lifecycleScope.launch {
            runCatching {
                client.fetchSchedule(
                    host = config.host,
                    schoolId = config.schoolId,
                    login = config.login,
                    password = config.password,
                    schoolName = config.schoolName
                )
            }.onSuccess { result ->
                val correctedId = result.schoolId
                if (correctedId != null && correctedId != config.schoolId) {
                    selectedSchoolId = correctedId
                    runCatching { store.saveConfig(config.copy(schoolId = correctedId)) }
                }
                val snapshot = ScheduleSnapshot(
                    studentName = result.studentName,
                    days = result.days,
                    syncedAt = System.currentTimeMillis()
                )
                store.saveSnapshot(snapshot)
                store.saveError(null)
                store.setRefreshing(false)
                ScheduleWidgetProvider.updateAll(this@MainActivity)
                AlarmScheduler.schedule(this@MainActivity)
                setBusy(false)
                renderSnapshot()
                showStatus(getString(R.string.status_ok))
            }.onFailure { error ->
                val message = Errors.message(error)
                store.saveError(message)
                store.setRefreshing(false)
                ScheduleWidgetProvider.updateAll(this@MainActivity)
                setBusy(false)
                showStatus(getString(R.string.status_error, message), isError = true)
            }
        }
    }

    private fun readHost(): String? {
        val raw = binding.hostInput.text?.toString()?.trim().orEmpty()
        if (raw.isBlank()) {
            showStatus(getString(R.string.fill_host), isError = true)
            binding.hostInput.requestFocus()
            return null
        }
        return try {
            NetSchoolClient.normalizeHost(raw)
        } catch (error: Exception) {
            showStatus(
                getString(R.string.status_error, error.message ?: "неверный адрес"),
                isError = true
            )
            null
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        binding.progress.visibility = if (value) View.VISIBLE else View.GONE
        binding.gosuslugiButton.isEnabled = !value
        binding.refreshButton.isEnabled = !value
        binding.passwordToggle.isEnabled = !value
        binding.syncButton.isEnabled = !value
        binding.searchSchoolButton.isEnabled = !value
        binding.syncButton.text = if (value) {
            "Обновление…"
        } else {
            getString(R.string.save_and_sync)
        }
    }

    private fun showStatus(text: String, isError: Boolean = false) {
        binding.statusText.text = text
        binding.statusText.setTextColor(
            ContextCompat.getColor(
                this,
                if (isError) android.R.color.holo_red_dark else R.color.muted
            )
        )
    }

    private fun renderSnapshot() {
        val snapshot = store.loadSnapshot()
        if (snapshot == null) {
            binding.previewText.text = getString(R.string.preview_placeholder)
            return
        }

        val today = LocalDate.now()
        val days = snapshot.days
            .filter { !it.date.isBefore(today) }
            .ifEmpty { snapshot.days }
            .take(3)

        val builder = StringBuilder()
        builder.append("Ученик: ").append(snapshot.studentName).append('\n')
        builder.append("Обновлено: ").append(
            Instant.ofEpochMilli(snapshot.syncedAt)
                .atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))
        ).append("\n\n")

        if (days.isEmpty()) {
            builder.append("В дневнике пока нет расписания.")
        } else {
            days.forEach { day ->
                val dateText = day.date.format(DateTimeFormatter.ofPattern("d MMMM", Locale("ru")))
                builder.append(dayLabel(day.date, today))
                    .append(", ")
                    .append(dateText)
                    .append('\n')
                if (day.lessons.isEmpty()) {
                    builder.append("  Уроков нет\n")
                } else {
                    day.lessons.forEachIndexed { index, lesson ->
                        builder.append("  ")
                            .append(lesson.number.takeIf { it > 0 } ?: (index + 1))
                            .append(". ")
                            .append(lesson.start.format(DateTimeFormatter.ofPattern("HH:mm")))
                            .append("  ")
                            .append(lesson.subject)
                        if (lesson.room.isNotBlank()) {
                            builder.append(" · каб. ").append(lesson.room)
                        }
                        if (lesson.marks.isNotEmpty()) {
                            builder.append(" · оценки: ")
                                .append(lesson.marks.joinToString("·"))
                        }
                        builder.append('\n')
                    }
                }
                builder.append('\n')
            }
        }

        binding.previewText.text = builder.toString().trim()
    }

    private fun dayLabel(date: LocalDate, today: LocalDate): String = when (date) {
        today -> "Сегодня"
        today.plusDays(1) -> "Завтра"
        else -> date.format(DateTimeFormatter.ofPattern("EEEE", Locale("ru")))
            .replaceFirstChar { it.uppercase() }
    }
}
