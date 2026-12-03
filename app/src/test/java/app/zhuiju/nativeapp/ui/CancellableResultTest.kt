package app.zhuiju.nativeapp.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertSame
import org.junit.Test

class CancellableResultTest {
    @Test
    fun cancellationIsRethrownInsteadOfConvertedToFailure() {
        val expected = CancellationException("superseded request")
        val actual = try {
            runBlocking { runCatchingCancellable<Unit> { throw expected } }
            null
        } catch (error: CancellationException) {
            error
        }

        assertSame(expected, actual)
    }

    @Test
    fun ordinaryFailureRemainsAvailableAsAResult() {
        val expected = IllegalStateException("request failed")
        val result = runBlocking { runCatchingCancellable<Unit> { throw expected } }

        assertSame(expected, result.exceptionOrNull())
    }
}