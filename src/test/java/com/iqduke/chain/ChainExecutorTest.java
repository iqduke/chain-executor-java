package com.iqduke.chain;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChainExecutorTest {

    @Test
    void annotationViolationFailsChainAndSkipsLaterSteps() {
        AtomicBoolean processed = new AtomicBoolean();

        ChainResult<UserCreateModel> result = new ChainExecutor<UserCreateModel>()
                .initData(new UserCreateModel(1, "张三", 17))
                .validateAnnotations()
                .validate("用户名不能为空", m -> m.getUsername() != null && !m.getUsername().isBlank())
                .process(ctx -> processed.set(true))
                .useTransaction(ctx -> processed.set(true))
                .execute();

        assertFalse(result.isSuccess());
        assertTrue(result.getErrorMessage().contains("年龄必须≥18"), result.getErrorMessage());
        assertFalse(processed.get());
        assertNull(result.getData());
        assertTrue(result.getElapsedMillis() >= 0);
    }

    @Test
    void successChainCarriesDataItemsAndLogs() {
        ChainResult<UserCreateModel> result = new ChainExecutor<UserCreateModel>()
                .withParameters(Map.of("operator", "admin"))
                .initData(new UserCreateModel(1, "张三", 20))
                .validateAnnotations()
                .process(ctx -> {
                    ctx.getData().setUsername("【正式用户】" + ctx.getData().getUsername());
                    ctx.getItems().put("BusinessStep", "用户信息格式化完成");
                })
                .useTransaction(ctx -> ctx.getItems().put("saved", Boolean.TRUE))
                .execute();

        assertTrue(result.isSuccess(), result.getErrorMessage());
        assertEquals("【正式用户】张三", result.getData().getUsername());
        assertEquals("admin", result.getContext().getParameters().get("operator"));
        assertEquals("用户信息格式化完成", result.getContext().getItems().get("BusinessStep"));
        assertEquals(Boolean.TRUE, result.getContext().getItems().get("saved"));
        assertTrue(result.getLogs().size() >= 4);
        assertTrue(result.getLogs().get(0).contains("ChainExecutorTest.successChainCarriesDataItemsAndLogs"),
                result.getLogs().get(0));
    }

    @Test
    void transactionFailureStopsChain() {
        AtomicBoolean afterTransaction = new AtomicBoolean();

        ChainResult<UserCreateModel> result = new ChainExecutor<UserCreateModel>()
                .initData(new UserCreateModel(1, "张三", 20))
                .useTransaction(ctx -> {
                    throw new IllegalStateException("数据库连接失败");
                })
                .process(ctx -> afterTransaction.set(true))
                .execute();

        assertFalse(result.isSuccess());
        assertEquals("事务回滚：数据库连接失败", result.getErrorMessage());
        assertFalse(afterTransaction.get());
    }

    @Test
    void processCanAbortChainWithOwnMessage() {
        ChainResult<UserCreateModel> result = new ChainExecutor<UserCreateModel>()
                .initData(new UserCreateModel(1, "张三", 20))
                .process(ctx -> {
                    throw new CustomValidationException("该用户名已被占用");
                })
                .execute();

        assertFalse(result.isSuccess());
        assertEquals("该用户名已被占用", result.getErrorMessage());
    }

    @Test
    void hooksReceiveFailureAndAlwaysRunAfter() {
        List<String> calls = new ArrayList<>();
        AtomicReference<Throwable> captured = new AtomicReference<>();

        ChainResult<UserCreateModel> failed = new ChainExecutor<UserCreateModel>()
                .initData(new UserCreateModel(1, "张三", 20))
                .validate("年龄必须大于 60", m -> m.getAge() > 60)
                .onError((ctx, ex) -> {
                    captured.set(ex);
                    calls.add("onError");
                })
                .onAfter(ctx -> calls.add("onAfter"))
                .execute();

        assertFalse(failed.isSuccess());
        assertEquals(List.of("onError", "onAfter"), calls);
        assertInstanceOf(CustomValidationException.class, captured.get());
        assertEquals(failed.getErrorMessage(), captured.get().getMessage());

        calls.clear();
        ChainResult<UserCreateModel> ok = new ChainExecutor<UserCreateModel>()
                .initData(new UserCreateModel(1, "张三", 20))
                .onError((ctx, ex) -> calls.add("onError"))
                .onAfter(ctx -> calls.add("onAfter"))
                .execute();

        assertTrue(ok.isSuccess());
        assertEquals(List.of("onAfter"), calls);
        assertSame(ok.getData(), ok.getContext().getData());
    }

    @Test
    void registeredServiceIsResolvableInsideProcess() {
        ChainResult<UserCreateModel> result = new ChainExecutor<UserCreateModel>()
                .withService(Greeter.class, name -> "hi " + name)
                .initData(new UserCreateModel(1, "张三", 20))
                .process(ctx -> ctx.getData().setUsername(ctx.getService(Greeter.class).orElseThrow().greet("张三")))
                .execute();

        assertTrue(result.isSuccess(), result.getErrorMessage());
        assertEquals("hi 张三", result.getData().getUsername());
    }

    @Test
    void nullDataSkipsAnnotationValidationStep() {
        ChainResult<UserCreateModel> result = new ChainExecutor<UserCreateModel>()
                .validateAnnotations()
                .process(ctx -> ctx.setData(new UserCreateModel(2, "李四", 30)))
                .execute();

        assertTrue(result.isSuccess(), result.getErrorMessage());
        assertEquals("李四", result.getData().getUsername());
    }

    interface Greeter {
        String greet(String name);
    }

    static class UserCreateModel {
        private final int id;
        @NotNull(message = "用户名不能为空")
        private String username;
        @Min(value = 18, message = "年龄必须≥18")
        @Max(value = 120, message = "年龄必须≤120")
        private int age;

        UserCreateModel(int id, String username, int age) {
            this.id = id;
            this.username = username;
            this.age = age;
        }

        int getId() {
            return id;
        }

        String getUsername() {
            return username;
        }

        void setUsername(String username) {
            this.username = username;
        }

        int getAge() {
            return age;
        }

        void setAge(int age) {
            this.age = age;
        }
    }
}
