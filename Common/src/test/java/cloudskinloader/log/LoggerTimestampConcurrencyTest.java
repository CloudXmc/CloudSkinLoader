package cloudskinloader.log;

import java.io.StringWriter;
import java.lang.reflect.Field;
import java.text.DateFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import static org.junit.Assert.*;

public class LoggerTimestampConcurrencyTest {
    @Test public void sharedFormatterIsImmutable() throws Exception {
        assertTrue("Logger must not share a mutable DateFormat across worker threads", formatter() instanceof DateTimeFormatter);
    }

    @Test public void adjacentInstantsRemainExactUnderConcurrentFormatting() throws Exception {
        Object formatter = formatter();
        DateTimeFormatter expected = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
        Instant boundary = Instant.parse("2026-10-24T12:35:00Z");
        AtomicInteger wrong = new AtomicInteger();
        ExecutorService workers = Executors.newFixedThreadPool(8); CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> pending = new ArrayList<>();
        try {
            for (int index = 0; index < 8; index++) {
                Instant instant = index % 2 == 0 ? boundary.minusMillis(1) : boundary;
                String target = expected.format(instant);
                pending.add(workers.submit(() -> {
                    try { start.await(); } catch (InterruptedException failure) { throw new AssertionError(failure); }
                    for (int count = 0; count < 25000; count++) {
                        try {
                            String actual = formatter instanceof DateTimeFormatter immutable ? immutable.format(instant) : ((DateFormat) formatter).format(Date.from(instant));
                            if (!target.equals(actual)) wrong.incrementAndGet();
                        } catch (RuntimeException failure) { wrong.incrementAndGet(); }
                    }
                }));
            }
            start.countDown(); for (Future<?> future : pending) future.get(30, TimeUnit.SECONDS);
            assertEquals("Concurrent timestamps must never mix the state of adjacent instants", 0, wrong.get());
        } finally { workers.shutdownNow(); }
    }

    @Test public void loggerKeepsItsExistingTimestampAndMessageShape() {
        StringWriter output = new StringWriter(); Logger logger = new Logger(output, "contract");
        logger.info("message");
        assertTrue(output.toString().matches("\\[\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\] \\[[^\\r\\n]+/INFO\\] \\[contract\\]: message\\r\\n"));
        logger.close();
    }

    private static Object formatter() throws Exception {
        Field field = Logger.class.getDeclaredField("DATE_FORMAT"); field.setAccessible(true); return field.get(null);
    }
}
