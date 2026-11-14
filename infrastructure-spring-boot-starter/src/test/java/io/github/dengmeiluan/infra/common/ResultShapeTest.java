package io.github.dengmeiluan.infra.common;

import org.junit.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * 形状契约：对照 quotehub com.quotehub.admin.common.{Result,PageResult,BizException}
 * 逐字段/逐方法签名断言（字段名、getter/setter、构造器、静态工厂零改动）。
 */
public class ResultShapeTest {

    // ---------------- Result ----------------

    @Test
    public void resultFields() throws Exception {
        assertEquals(int.class, Result.class.getDeclaredField("code").getType());
        assertEquals(String.class, Result.class.getDeclaredField("message").getType());
        assertEquals(Object.class, Result.class.getDeclaredField("data").getType());
    }

    @Test
    public void resultAccessorsAndConstructors() throws Exception {
        assertEquals(int.class, Result.class.getDeclaredMethod("getCode").getReturnType());
        assertEquals(String.class, Result.class.getDeclaredMethod("getMessage").getReturnType());
        assertEquals(Object.class, Result.class.getDeclaredMethod("getData").getReturnType());
        Result.class.getDeclaredMethod("setCode", int.class);
        Result.class.getDeclaredMethod("setMessage", String.class);
        Result.class.getDeclaredMethod("setData", Object.class);
        Result.class.getDeclaredConstructor();
        Result.class.getDeclaredConstructor(int.class, String.class, Object.class);
    }

    @Test
    public void resultStaticFactories() throws Exception {
        List<Method> factories = Arrays.asList(
                Result.class.getDeclaredMethod("ok"),
                Result.class.getDeclaredMethod("ok", Object.class),
                Result.class.getDeclaredMethod("fail", String.class),
                Result.class.getDeclaredMethod("fail", int.class, String.class));
        for (Method m : factories) {
            assertTrue(m + " 应为 static", Modifier.isStatic(m.getModifiers()));
            assertEquals(m + " 返回类型应为 Result", Result.class, m.getReturnType());
        }
    }

    @Test
    public void resultFactorySemantics() {
        Result<Object> ok = Result.ok();
        assertEquals(200, ok.getCode());
        assertEquals("操作成功", ok.getMessage());
        assertNull(ok.getData());

        Result<String> okWithData = Result.ok("payload");
        assertEquals(200, okWithData.getCode());
        assertEquals("操作成功", okWithData.getMessage());
        assertEquals("payload", okWithData.getData());

        Result<Object> fail = Result.fail("bad");
        assertEquals(500, fail.getCode());
        assertEquals("bad", fail.getMessage());
        assertNull(fail.getData());

        Result<Object> failWithCode = Result.fail(403, "no");
        assertEquals(403, failWithCode.getCode());
        assertEquals("no", failWithCode.getMessage());
        assertNull(failWithCode.getData());
    }

    // ---------------- PageResult ----------------

    @Test
    public void pageResultShape() throws Exception {
        assertEquals(long.class, PageResult.class.getDeclaredField("total").getType());
        assertEquals(List.class, PageResult.class.getDeclaredField("records").getType());
        assertEquals(long.class, PageResult.class.getDeclaredMethod("getTotal").getReturnType());
        assertEquals(List.class, PageResult.class.getDeclaredMethod("getRecords").getReturnType());
        PageResult.class.getDeclaredMethod("setTotal", long.class);
        PageResult.class.getDeclaredMethod("setRecords", List.class);
        PageResult.class.getDeclaredConstructor();
        PageResult.class.getDeclaredConstructor(long.class, List.class);
    }

    // ---------------- BizException ----------------

    @Test
    public void bizExceptionShape() throws Exception {
        assertEquals(RuntimeException.class, BizException.class.getSuperclass());
        Constructor<BizException> ctor = BizException.class.getDeclaredConstructor(String.class);
        assertEquals("boom", ctor.newInstance("boom").getMessage());
    }
}
