package com.aresstack.askai.research.agent;

import com.aresstack.askai.plugin.api.service.UiExecutor;
import org.junit.After;
import org.junit.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * {@link OnceOnUi}: a stop from an MCP client runs once, on the UI thread or, when that does not answer, on the
 * calling thread, and the answer waits for the copy that runs it.
 */
public class OnceOnUiTest {

    /** A UI thread of its own, as the Swing EDT is to an MCP client. */
    private final ExecutorService edt = Executors.newSingleThreadExecutor(new java.util.concurrent.ThreadFactory() {
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "fake-edt");
            thread.setDaemon(true);
            return thread;
        }
    });
    private final UiExecutor ui = new UiExecutor() {
        public boolean isUiThread() {
            return "fake-edt".equals(Thread.currentThread().getName());
        }

        public void execute(Runnable runnable) {
            edt.execute(runnable);
        }

        public void assertUiThread() {
        }
    };
    private final List<String> log = new CopyOnWriteArrayList<String>();
    private final Consumer<String> logger = new Consumer<String>() {
        public void accept(String line) {
            log.add(line);
        }
    };
    private final AtomicInteger runs = new AtomicInteger();

    @After
    public void stopTheEdt() {
        edt.shutdownNow();
    }

    /** Counts its runs and names the thread it ran on. */
    private Supplier<String> task(final CountDownLatch began, final CountDownLatch release) {
        return new Supplier<String>() {
            public String get() {
                runs.incrementAndGet();
                if (began != null) {
                    began.countDown();
                }
                if (release != null) {
                    try {
                        release.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }
                return Thread.currentThread().getName();
            }
        };
    }

    /** Keeps the UI thread busy until the latch opens. */
    private void blockEdt(final CountDownLatch until) {
        edt.execute(new Runnable() {
            public void run() {
                try {
                    until.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        });
    }

    private void awaitEdtIdle() throws InterruptedException {
        final CountDownLatch idle = new CountDownLatch(1);
        edt.execute(new Runnable() {
            public void run() {
                idle.countDown();
            }
        });
        assertTrue(idle.await(10, TimeUnit.SECONDS));
    }

    @Test
    public void withoutAUiThreadOrOnItTheTaskRunsAtOnce() throws Exception {
        assertEquals(Thread.currentThread().getName(), OnceOnUi.call(null, task(null, null), "pending", 100, logger));
        final String[] onUi = new String[1];
        edt.submit(new Runnable() {
            public void run() {
                onUi[0] = OnceOnUi.call(ui, task(null, null), "pending", 100, logger);
            }
        }).get(10, TimeUnit.SECONDS);
        assertEquals("fake-edt", onUi[0]);
        assertEquals(2, runs.get());
        assertTrue(log.toString(), log.isEmpty());
    }

    @Test
    public void aUiThreadThatAnswersRunsTheTaskAndTheCallerGetsItsResult() {
        assertEquals("fake-edt", OnceOnUi.call(ui, task(null, null), "pending", 10_000, logger));
        assertEquals(1, runs.get());
        assertTrue(log.toString(), log.isEmpty());
    }

    @Test
    public void aBusyUiThreadLetsTheCallerRunTheTaskAndItsOwnCopyDoesNothingLater() throws Exception {
        CountDownLatch busy = new CountDownLatch(1);
        blockEdt(busy);

        String ranOn = OnceOnUi.call(ui, task(null, null), "pending", 200, logger);

        assertEquals(Thread.currentThread().getName(), ranOn);
        busy.countDown();
        awaitEdtIdle();
        assertEquals("the UI thread's copy came too late and did nothing", 1, runs.get());
        assertEquals(1, log.size());
    }

    @Test
    public void aUiCopyThatBeganAtTheLimitIsWaitedForAndTheCallerGetsItsResult() throws Exception {
        // the copy on the UI thread holds the task when the caller's wait runs out: the caller must not answer
        // "nothing happened" while that copy still works, it waits for it
        final CountDownLatch fallback = new CountDownLatch(1);
        final CountDownLatch began = new CountDownLatch(1);
        Consumer<String> watching = new Consumer<String>() {
            public void accept(String line) {
                log.add(line);
                if (line.contains("did not answer")) {
                    // the UI thread's copy holds the task before the caller tries: no timing assumption
                    awaitOrFail(began);
                    fallback.countDown();
                }
            }
        };

        // the copy has the second wait to end once the fallback opens it: ample
        String result = OnceOnUi.call(ui, task(began, fallback), "pending", 2_000, watching);

        assertTrue(began.await(0, TimeUnit.SECONDS));
        assertEquals("fake-edt", result);
        assertEquals(1, runs.get());
        assertEquals(log.toString(), 1, log.size());
    }

    @Test
    public void aUiCopyThatStillRunsAfterTheSecondWaitGivesTheStillRunningAnswerAndEndsOnItsOwn() throws Exception {
        final CountDownLatch began = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        String pending = new String("pending");

        String result = OnceOnUi.call(ui, task(began, release), pending, 200, claimedFirst(began));

        assertSame(pending, result);
        assertEquals(2, log.size());
        release.countDown();
        awaitEdtIdle();
        assertEquals("the task ran once, on the UI thread", 1, runs.get());
    }

    @Test
    public void aFailureOfAUiCopyTheCallerStoppedWaitingForStillReachesTheLog() throws Exception {
        final CountDownLatch began = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        String result = OnceOnUi.call(ui, new Supplier<String>() {
            public String get() {
                began.countDown();
                awaitOrFail(release);
                throw new IllegalStateException("queue refused");
            }
        }, "pending", 200, claimedFirst(began));

        assertEquals("pending", result);
        release.countDown();
        awaitEdtIdle();
        assertEquals(log.toString(), 3, log.size());
        assertTrue(log.get(2), log.get(2).startsWith("the task failed: java.lang.IllegalStateException: queue refused"));
    }

    /** A log that, on the fallback, first waits until the UI thread's copy holds the task. */
    private Consumer<String> claimedFirst(final CountDownLatch began) {
        return new Consumer<String>() {
            public void accept(String line) {
                if (line.contains("did not answer")) {
                    awaitOrFail(began);
                }
                log.add(line);
            }
        };
    }

    private static void awaitOrFail(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("timed out");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted");
        }
    }

    @Test
    public void aFailureOnTheUiThreadReachesTheCaller() {
        final IllegalStateException failure = new IllegalStateException("queue refused");
        try {
            OnceOnUi.call(ui, new Supplier<String>() {
                public String get() {
                    throw failure;
                }
            }, "pending", 10_000, logger);
            fail("the failure was lost");
        } catch (IllegalStateException caught) {
            assertSame(failure, caught);
        }
    }

    @Test
    public void aLogThatFailsDoesNotReplaceTheTasksFailure() {
        final IllegalStateException failure = new IllegalStateException("queue refused");
        Consumer<String> failingLog = new Consumer<String>() {
            public void accept(String line) {
                throw new IllegalArgumentException("log full");
            }
        };
        try {
            OnceOnUi.call(ui, new Supplier<String>() {
                public String get() {
                    throw failure;
                }
            }, "pending", 10_000, failingLog);
            fail("the failure was lost");
        } catch (IllegalStateException caught) {
            assertSame(failure, caught);
            assertEquals("log full", caught.getSuppressed()[0].getMessage());
        }
    }

    @Test
    public void aLogThatThrowsTheTasksOwnFailureOnTheCallingThreadStillGivesThatFailure() throws Exception {
        final IllegalStateException failure = new IllegalStateException("sink disposed");
        Consumer<String> sameFailure = new Consumer<String>() {
            public void accept(String line) {
                if (line.startsWith("the task failed")) {
                    throw failure; // the same sink, the same stored exception
                }
            }
        };
        CountDownLatch busy = new CountDownLatch(1);
        blockEdt(busy);
        try {
            OnceOnUi.call(ui, new Supplier<String>() {
                public String get() {
                    throw failure;
                }
            }, "pending", 200, sameFailure);
            fail("the failure was lost");
        } catch (IllegalStateException caught) {
            assertSame(failure, caught);
            assertEquals(0, caught.getSuppressed().length);
        } finally {
            busy.countDown();
        }
        awaitEdtIdle();
    }

    @Test
    public void aFailureOnTheCallingThreadReachesTheCaller() throws Exception {
        CountDownLatch busy = new CountDownLatch(1);
        blockEdt(busy);
        final Thread caller = Thread.currentThread();
        try {
            OnceOnUi.call(ui, new Supplier<String>() {
                public String get() {
                    assertSame(caller, Thread.currentThread());
                    throw new IllegalArgumentException("stop failed");
                }
            }, "pending", 200, logger);
            fail("the failure was lost");
        } catch (IllegalArgumentException caught) {
            assertEquals("stop failed", caught.getMessage());
        } finally {
            busy.countDown();
        }
        awaitEdtIdle();
        assertEquals(log.toString(), 2, log.size());
        assertTrue(log.get(1), log.get(1).startsWith("the task failed: java.lang.IllegalArgumentException: stop failed"));
    }
}
