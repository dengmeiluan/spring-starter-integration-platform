package io.github.dengmeiluan.testing;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 测试用**日志捕获器**（2026-11-14，替代三份私有拷贝）。
 *
 * <h3>为什么必须共享一份</h3>
 * 此前每个测试类各带一个 {@code private static final class TestLogCapture}，
 * 三份实现都是「往同一个 SLF4J logger 上 {@code addAppender}、读自己那份、{@code close} 时
 * {@code detachAppender}」。三个坑叠在一起就会出随机红：
 *
 * <ol>
 *   <li>**共享 logger 会串味**：两个测试类捕获同一个 logger 时，双方都能收到对方的事件；</li>
 *   <li>**additivity 没关**：事件还会继续往父 logger 传，父 logger 上的捕获器也被喂了一份；</li>
 *   <li>**close 不幂等**：重复关闭会对别人的 appender 做 detach。</li>
 * </ol>
 *
 * 症状是「全量跑红、单跑绿」，而**被测代码完全没问题**——这是最贵的一类红，
 * 因为它教人「重跑一次就好」。
 *
 * <h3>用法</h3>
 * <pre>{@code
 * try (LogCapture capture = LogCapture.of(SomeClass.class)) {
 *     doSomething();
 *     assertThat(capture.text()).contains("...");
 * }
 * }</pre>
 *
 * <h3>四条保证</h3>
 * <ol>
 *   <li>构造时 {@code setAdditive(false)} —— 事件不再往父 logger 传；</li>
 *   <li>**构造时把 level 明确设到 {@link Level#TRACE}** —— 见下；</li>
 *   <li>{@link #close()} 幂等，并**原样还原** additivity 与 level；</li>
 *   <li>{@link #text()} 只返回**本捕获器**收到的事件。</li>
 * </ol>
 *
 * <h3>为什么必须自己管 level（2026-11-14 实测）</h3>
 * 只挂 appender 不够：**事件在源头就按级别被过滤掉了**，appender 收不到任何东西。
 * 全量跑时某个 Spring 上下文测试把 root 抬到了 WARN，于是 {@code log.info(...)} 的
 * 断言集体变成「日志为空」——而**单跑这两个类是全绿的**，因为那时 root 还是 INFO。
 * 症状是「全量红、单跑绿、与被测代码无关」，最容易被误读成偶发，然后教人「重跑一次就好」。
 *
 * <p>所以：构造时把该 logger 的 level 显式设到 TRACE（并记住原值），关闭时还原。
 * 这样捕获器无论被谁先跑过，都拿到同样的东西。
 */
public final class LogCapture implements AutoCloseable {

    private final Logger logger;
    private final ListAppender<ILoggingEvent> appender = new ListAppender<ILoggingEvent>();
    private final boolean previousAdditive;
    private final Level previousLevel;
    private boolean closed;

    private LogCapture(Class<?> type) {
        this.logger = (Logger) LoggerFactory.getLogger(type);
        this.previousAdditive = logger.isAdditive();
        this.previousLevel = logger.getLevel();
        // 关键 1：不往父 logger 传，避免污染/被污染
        logger.setAdditive(false);
        // 关键 2：显式设级别。只挂 appender 不够——级别过滤发生在**源头**，
        // root 若被别的测试抬到 WARN，log.info 根本不会到达任何 appender。
        logger.setLevel(Level.TRACE);
        appender.start();
        logger.addAppender(appender);
    }

    /** 捕获 {@code type} 对应的 logger。 */
    public static LogCapture of(Class<?> type) {
        return new LogCapture(type);
    }

    /** 已捕获的全部事件（格式化后的消息，按时间顺序）。 */
    public List<String> messages() {
        return appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.toList());
    }

    /**
     * 已捕获的**原始事件**（需要看 level / throwable 时用）。
     *
     * <p>三份旧拷贝里有的只给 {@code text()}，有的还要检查 {@code getLevel()} 与
     * {@code getThrowableProxy()}——共享版必须同时满足两边的用法，否则统一时就得改断言。
     */
    public List<ILoggingEvent> events() {
        return appender.list;
    }

    /** 已捕获的全部事件拼成一段文本。 */
    public String text() {
        return String.join("\n", messages());
    }

    /** 清空已捕获内容（同一测试内分阶段断言时用）。 */
    public void reset() {
        appender.list.clear();
    }

    @Override
    public void close() {
        if (closed) {
            // 幂等：重复关闭不得影响别人的 appender
            return;
        }
        closed = true;
        logger.detachAppender(appender);
        appender.stop();
        // 原样还原：别的测试可能正依赖它
        logger.setLevel(previousLevel);
        logger.setAdditive(previousAdditive);
    }
}
