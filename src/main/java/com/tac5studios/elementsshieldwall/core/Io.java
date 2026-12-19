package com.tac5studios.elementsshieldwall.core;

import com.tac5studios.elementsshieldwall.ElementsShieldWall;
import com.tac5studios.elementsshieldwall.config.Cfg;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Everything slow runs here, off the server thread: file writes, web lookups, list downloads. */
public final class Io {

    private static ExecutorService files;
    private static ExecutorService web;
    public static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    private Io() {}

    public static synchronized void start() {
        if (files == null || files.isShutdown()) {
            files = Executors.newSingleThreadExecutor(named("ShieldWall IO")); // one thread keeps writes in order
        }
        if (web == null || web.isShutdown()) {
            int n = Math.max(1, Math.min(4, Cfg.PERF.num("io_threads", 2)));
            web = Executors.newFixedThreadPool(n, named("ShieldWall Web"));
        }
    }

    private static java.util.concurrent.ThreadFactory named(String name) {
        AtomicInteger i = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, name + " #" + i.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }

    public static void file(Runnable r) {
        if (files == null) start();
        files.execute(wrap(r));
    }

    public static void web(Runnable r) {
        if (web == null) start();
        web.execute(wrap(r));
    }

    private static Runnable wrap(Runnable r) {
        return () -> {
            try {
                r.run();
            } catch (Throwable t) {
                ElementsShieldWall.LOGGER.error("[ShieldWall] Background task failed", t);
            }
        };
    }

    /** Server stopping: let pending writes finish. */
    public static synchronized void stop() {
        for (ExecutorService e : new ExecutorService[]{files, web}) {
            if (e == null) continue;
            e.shutdown();
            try {
                if (!e.awaitTermination(5, TimeUnit.SECONDS)) e.shutdownNow();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        files = null;
        web = null;
    }

    public static String userAgent() {
        return "ElementsShieldWall/" + ElementsShieldWall.version() + " (server)";
    }
}
