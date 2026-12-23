package com.samgim.realtime;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/** 스레드 하나로 넣은 순서대로 실행한다. 커밋 뒤의 상태를 차례로 읽어 보내면 옛 상태가 늦게 도착하지 않는다. */
@Component
public class EventExecutor implements DisposableBean {
    private static final Logger log = LoggerFactory.getLogger(EventExecutor.class);

    private final ExecutorService executor =
            Executors.newSingleThreadExecutor(Thread.ofPlatform().name("events").factory());

    public void execute(Runnable task) {
        try {
            executor.execute(() -> run(task));
        } catch (RejectedExecutionException exception) {
            log.debug("종료 중이라 이벤트를 버립니다.", exception);
        }
    }

    @Override
    public void destroy() throws InterruptedException {
        executor.shutdown();
        if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
            executor.shutdownNow();
        }
    }

    private static void run(Runnable task) {
        try {
            task.run();
        } catch (RuntimeException | Error exception) {
            log.error("이벤트를 처리하지 못했습니다.", exception);
        }
    }
}
