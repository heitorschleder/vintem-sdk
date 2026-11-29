package dev.vintem.sdk;

import java.time.Duration;

/** Waits between retries; replaced by a recording fake in tests. */
@FunctionalInterface
interface Sleeper {
    Sleeper THREAD = Thread::sleep;

    void sleep(Duration duration) throws InterruptedException;
}
