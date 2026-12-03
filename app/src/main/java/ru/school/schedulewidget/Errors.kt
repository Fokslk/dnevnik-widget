package ru.school.schedulewidget

import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

object Errors {
    fun message(error: Throwable): String = when (error) {
        is UnknownHostException ->
            "Не удалось найти сайт. Проверьте адрес и интернет."
        is SocketTimeoutException ->
            "Сайт не ответил вовремя. Попробуйте ещё раз."
        is SSLException ->
            "Ошибка защищённого соединения (HTTPS). Проверьте адрес сайта."
        is NetSchoolException ->
            error.message ?: "Ошибка дневника"
        else ->
            error.message?.takeIf { it.isNotBlank() } ?: "Неизвестная ошибка"
    }
}
