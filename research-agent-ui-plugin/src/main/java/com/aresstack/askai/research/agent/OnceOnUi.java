package com.aresstack.askai.research.agent;

import com.aresstack.askai.plugin.api.service.UiExecutor;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Runs a task once, on the UI thread, and gives its result to a caller on another thread (an MCP client's
 * {@code /stop-search-plan}). Should the UI thread not take the task up within the wait, it runs on the calling
 * thread instead. Exactly one of the two copies runs it: once one has begun, the other does nothing, and the caller
 * waits for the one that began, so it never reports before the task has done its work. A failure of the task reaches
 * the caller, wherever the task ran, and the log, also when the caller has stopped waiting.
 */
final class OnceOnUi {

    private OnceOnUi() {
    }

    /**
     * @param ui           the UI thread ({@code null}: the task runs here)
     * @param task         the work; it runs once
     * @param stillRunning what the caller gets when the UI thread's copy began but had not ended within a second wait
     *                     (it ends on its own)
     * @param waitMillis   how long the caller waits for the UI thread, and once more for a copy there that began
     * @param log          where the fallback and a failure of the task are noted
     */
    static <T> T call(UiExecutor ui, final Supplier<T> task, T stillRunning, long waitMillis, Consumer<String> log) {
        if (ui == null || ui.isUiThread()) {
            return task.get();
        }
        final AtomicBoolean claimed = new AtomicBoolean();
        final CountDownLatch finished = new CountDownLatch(1);
        final AtomicReference<T> value = new AtomicReference<T>();
        final AtomicReference<Throwable> failure = new AtomicReference<Throwable>();
        final Runnable once = new Runnable() {
            public void run() {
                if (!claimed.compareAndSet(false, true)) {
                    return; // the other copy runs it
                }
                try {
                    value.set(task.get());
                } catch (RuntimeException | Error failed) {
                    failure.set(failed);
                    try {
                        // in the log too: a caller that stopped waiting never sees it
                        log.accept("the task failed: " + stackTrace(failed));
                    } catch (RuntimeException logFailed) {
                        if (logFailed != failed) {
                            failed.addSuppressed(logFailed); // the task's failure stays the one the caller gets
                        }
                    }
                } finally {
                    finished.countDown();
                }
            }
        };
        ui.execute(once);
        if (!await(finished, waitMillis)) {
            note(log, "the UI thread did not answer: running on the calling thread");
            once.run(); // nothing when the UI thread's copy began meanwhile: then wait for that one
            if (!await(finished, waitMillis)) {
                note(log, "the UI thread's copy still runs");
                return stillRunning;
            }
        }
        Throwable failed = failure.get();
        if (failed instanceof RuntimeException) {
            throw (RuntimeException) failed;
        }
        if (failed instanceof Error) {
            throw (Error) failed;
        }
        return value.get();
    }

    /** A line in the log; a log that fails does not stop the task. */
    private static void note(Consumer<String> log, String line) {
        try {
            log.accept(line);
        } catch (RuntimeException ignored) {
            // the log is a by-product
        }
    }

    private static String stackTrace(Throwable failed) {
        java.io.StringWriter text = new java.io.StringWriter();
        failed.printStackTrace(new java.io.PrintWriter(text));
        return text.toString().trim();
    }

    private static boolean await(CountDownLatch latch, long waitMillis) {
        if (latch.getCount() == 0) {
            return true; // an interrupted caller still sees a copy that ended
        }
        try {
            return latch.await(waitMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return latch.getCount() == 0;
        }
    }
}
