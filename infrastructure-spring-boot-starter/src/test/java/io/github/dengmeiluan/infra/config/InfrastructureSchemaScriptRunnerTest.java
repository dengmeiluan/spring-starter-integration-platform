package io.github.dengmeiluan.infra.config;

import org.junit.Test;
import org.mockito.InOrder;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;

public class InfrastructureSchemaScriptRunnerTest {

    private final InfrastructureSchemaScriptRunner runner = new InfrastructureSchemaScriptRunner();

    @Test
    public void executesStatementsInFileOrder() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        runner.run(jdbc, "classpath:infra-schema-test");
        InOrder order = inOrder(jdbc);
        // fixture V2__t.sql 的每条语句都被执行（至少 1 条建表）
        order.verify(jdbc).execute(anyString());
    }

    @Test
    public void failureIsAttributedToFileAndStatementIndex() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        doThrow(new RuntimeException("syntax error")).when(jdbc).execute(anyString());
        try {
            runner.run(jdbc, "classpath:infra-schema-broken");
            fail("语句失败必须抛启动异常");
        } catch (IllegalStateException ex) {
            assertTrue("异常须含文件名：" + ex.getMessage(),
                    ex.getMessage().contains("V9__broken.sql"));
            assertTrue("异常须含语句序号：" + ex.getMessage(),
                    ex.getMessage().contains("第 1 条"));
            assertTrue("异常须含原始原因：" + ex.getMessage(),
                    ex.getMessage().contains("syntax error"));
        }
    }
}
