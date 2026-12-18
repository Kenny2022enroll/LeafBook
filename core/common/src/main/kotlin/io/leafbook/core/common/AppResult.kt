package io.leafbook.core.common

import io.leafbook.core.common.log.AppLog
import kotlinx.coroutines.CancellationException

/** Result type used across repository boundaries; failures always carry the cause. */
sealed interface AppResult<out T> {
    data class Success<T>(val value: T) : AppResult<T>
    data class Failure(val error: Throwable, val message: String? = error.message) : AppResult<Nothing>

    val isSuccess: Boolean get() = this is Success
}

/**
 * Runs [block], converting any non-cancellation throwable into [AppResult.Failure].
 * `CancellationException` is always rethrown so coroutine cancellation keeps working.
 */
inline fun <T> appResult(block: () -> T): AppResult<T> = try {
    AppResult.Success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    AppLog.e("AppResult", "Operation failed", e)
    AppResult.Failure(e)
}

inline fun <T, R> AppResult<T>.map(transform: (T) -> R): AppResult<R> = when (this) {
    is AppResult.Success -> AppResult.Success(transform(value))
    is AppResult.Failure -> this
}

inline fun <T> AppResult<T>.getOrElse(onFailure: (Throwable) -> T): T = when (this) {
    is AppResult.Success -> value
    is AppResult.Failure -> onFailure(error)
}

val <T> AppResult<T>.orNull: T? get() = (this as? AppResult.Success)?.value
