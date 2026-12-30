package dev.luancher.mod;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static dev.luancher.mod.ModelMesh.require;

/** Only the client manipulates jobs. The worker sees a workspace and a filename, never Lua, a world or GPU state. */
final class ModelImports {
    private ModelImports() {}

    private static final int LIMIT = 2;
    private static final long TIMEOUT = TimeUnit.MINUTES.toNanos(1);
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(LIMIT), Thread.ofPlatform().inheritInheritableThreadLocals(false)
            .daemon().priority(Thread.NORM_PRIORITY - 1).name("Luancher model importer").factory());
    private static final Map<Integer, Job> JOBS = new LinkedHashMap<>();
    private static int nextJob = 1;

    private static final class Job {
        final LuaScript owner;
        final String path;
        final FutureTask<ModelMesh> task;
        long lastPoll = System.nanoTime();

        Job(LuaScript owner, String path, FutureTask<ModelMesh> task) {
            this.owner = owner;
            this.path = path;
            this.task = task;
        }

        void cancel() {
            task.cancel(true);
            WORKER.remove(task);
        }
    }

    static int start(LuaScript owner, Path root, String path) {
        return submit(owner, path, new FutureTask<>(() -> ModelMesh.load(root, path)));
    }

    static int submit(LuaScript owner, String path, FutureTask<ModelMesh> task) {
        require(path != null && !path.isBlank() && path.length() <= 4096, "Expected a model path (1 to 4096 characters)");
        require(JOBS.size() < LIMIT, "Two model imports are pending. Poll a previous import first");
        Job job = new Job(owner, path, task);
        WORKER.execute(job.task);
        int id = nextJob++;
        JOBS.put(id, job);
        return id;
    }

    record Result(String path, ModelMesh mesh) {}

    /** A finished job is consumed exactly once, including failures. Never wait for the worker. */
    static Result poll(LuaScript owner, int id) {
        Job job = JOBS.get(id);
        require(job != null && job.owner == owner, "Unknown, expired or already collected model import");
        job.lastPoll = System.nanoTime();
        Future.State state = job.task.state();
        if (state == Future.State.RUNNING) return null;
        JOBS.remove(id);
        if (state == Future.State.FAILED) throw ModelApi.failure(job.task.exceptionNow());
        require(state == Future.State.SUCCESS, "Model import was cancelled");
        return new Result(job.path, job.task.resultNow());
    }

    static void release(LuaScript owner) {
        JOBS.values().removeIf(job -> {
            if (job.owner != owner) return false;
            job.cancel();
            return true;
        });
    }

    static void expire() {
        if (!JOBS.isEmpty()) expire(System.nanoTime());
    }

    static void expire(long now) {
        if (JOBS.isEmpty()) return;
        JOBS.values().removeIf(job -> {
            if (now - job.lastPoll < TIMEOUT) return false;
            job.cancel();
            return true;
        });
    }
}
