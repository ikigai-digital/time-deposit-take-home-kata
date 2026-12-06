package org.ikigaidigital.observability

import org.ikigaidigital.domain.FailureClassification
import org.ikigaidigital.domain.OperationFailure
import org.springframework.dao.NonTransientDataAccessException
import org.springframework.dao.RecoverableDataAccessException
import org.springframework.dao.TransientDataAccessException
import org.springframework.transaction.CannotCreateTransactionException
import java.sql.SQLException

private val sqlStatePattern = Regex("[0-9A-Z]{5}")
private val transientClasses = setOf("08", "40", "53")
private val permanentClasses = setOf("0A", "22", "23", "28", "3D", "3F", "42", "44", "54", "F0")
private val transientStates = setOf("55P03", "57014", "57P01", "57P02", "57P03", "57P05")
private val permanentStates = setOf("40002", "53400", "57P04")

internal fun classifyOperationFailure(error: Throwable): OperationFailure {
    val causes = generateSequence(error) { it.cause }.take(16).toList()
    val sqlError = causes.filterIsInstance<SQLException>()
        .firstOrNull { it.sqlState?.matches(sqlStatePattern) == true }
    val sqlState = sqlError?.sqlState
    val sqlClass = sqlState?.take(2)

    val classification = when {
        sqlState in permanentStates || sqlClass in permanentClasses -> FailureClassification.PERMANENT
        sqlState in transientStates || sqlClass in transientClasses -> FailureClassification.TRANSIENT
        sqlState != null -> FailureClassification.UNKNOWN
        causes.any { it is TransientDataAccessException || it is RecoverableDataAccessException ||
            it is CannotCreateTransactionException } -> FailureClassification.TRANSIENT
        causes.any { it is NonTransientDataAccessException } -> FailureClassification.PERMANENT
        else -> FailureClassification.UNKNOWN
    }

    val source = sqlError ?: causes.last()
    val exceptionType = source.javaClass.simpleName
    // Database messages and nested exceptions can contain SQL values. Keep only the frames.
    val safeStack = if (classification == FailureClassification.UNKNOWN) {
        Throwable(exceptionType).apply { stackTrace = source.stackTrace }
    } else null

    return OperationFailure(classification, sqlState, exceptionType, safeStack)
}
