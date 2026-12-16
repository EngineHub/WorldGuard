/*
 * WorldGuard, a suite of tools for Minecraft
 * Copyright (C) sk89q <http://www.sk89q.com>
 * Copyright (C) WorldGuard team and contributors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as published by the
 * Free Software Foundation, either version 3 of the License, or (at your
 * option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

package com.sk89q.worldguard.util.concurrent;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link EvenMoreExecutors}.
 */
public class EvenMoreExecutorsTest {

    /**
     * A submission that finds the queue full must not escape as a
     * {@code RejectedExecutionException}. It runs on the submitting thread instead,
     * so callers such as event listeners never see the rejection.
     */
    @Test
    public void testOverflowRunsTaskOnCallingThread() throws InterruptedException {
        ExecutorService executor = EvenMoreExecutors.newBoundedCachedThreadPool(0, 1, 1);
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Thread> ranOn = new AtomicReference<>();
        try {
            executor.execute(() -> {
                running.countDown();
                await(release);
            });
            assertTrue(running.await(10, TimeUnit.SECONDS), "worker thread did not start");

            // The only worker is busy, so this one takes the single queue slot
            executor.execute(() -> { });

            assertDoesNotThrow(() -> executor.execute(() -> ranOn.set(Thread.currentThread())));
            assertSame(Thread.currentThread(), ranOn.get(),
                    "the overflowing task should have run on the calling thread");
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    /**
     * The queue stays bounded: a submission under the limit is queued and does not
     * run inline.
     */
    @Test
    public void testQueuedTaskDoesNotRunInline() throws InterruptedException {
        ExecutorService executor = EvenMoreExecutors.newBoundedCachedThreadPool(0, 1, 1);
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Thread> ranOn = new AtomicReference<>();
        try {
            executor.execute(() -> {
                running.countDown();
                await(release);
            });
            assertTrue(running.await(10, TimeUnit.SECONDS), "worker thread did not start");

            executor.execute(() -> ranOn.set(Thread.currentThread()));
            assertNull(ranOn.get(), "a task inside the queue limit should not run inline");
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

}
