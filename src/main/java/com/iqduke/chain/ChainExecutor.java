package com.iqduke.chain;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * 链式业务执行器：把初始化、校验、处理、事务编排成一条声明式调用链。
 *
 * <p>任一步骤失败后只记录错误并中断后续步骤，异常不会向外传播；最终由 {@link #execute()}
 * 汇总成 {@link ChainResult}（含耗时与全链路日志）。
 *
 * <pre>{@code
 * ChainResult<UserCreateModel> result = new ChainExecutor<UserCreateModel>()
 *         .initData(new UserCreateModel(1, "张三", 17))
 *         .validateAnnotations()
 *         .validate("用户名不能为空", m -> m.getUsername() != null && !m.getUsername().isBlank())
 *         .process(ctx -> ctx.getItems().put("step", "格式化完成"))
 *         .useTransaction(ctx -> repository.save(ctx.getData()))
 *         .execute();
 * }</pre>
 *
 * <p>实例非线程安全，一条链一个实例，用完即弃。
 *
 * @param <T> 业务数据类型
 */
public final class ChainExecutor<T> {

    private static final DateTimeFormatter LOG_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    private final ChainContext<T> ctx = new ChainContext<>();
    private final List<String> logs = new ArrayList<>();
    private final long startNanos = System.nanoTime();
    private final String caller;

    private Consumer<ChainContext<T>> beforeHook;
    private Consumer<ChainContext<T>> afterHook;
    private BiConsumer<ChainContext<T>, Throwable> errorHook;

    public ChainExecutor() {
        this.caller = captureCaller();
        log("ChainExecutor", "链式执行器初始化完成（已捕获调用方信息）");
    }

    /**
     * 构造时捕获业务调用方的类名.方法名，用于日志定位。
     */
    private static String captureCaller() {
        return StackWalker.getInstance()
                .walk(frames -> frames.skip(2)
                        .findFirst()
                        .map(f -> f.getClassName() + "." + f.getMethodName())
                        .orElse("UnknownCaller"));
    }

    // ---------------------------------------------------------------- 配置

    /**
     * 注册一个服务，供步骤内 {@code ctx.getService(type)} 取用（对应 .NET 版的 IServiceProvider）。
     */
    public <S> ChainExecutor<T> withService(Class<S> type, S service) {
        if (ctx.hasError()) {
            return this;
        }
        ctx.putService(type, service);
        log("WithService", "服务注册完成：" + type.getName());
        return this;
    }

    /**
     * 写入链路入参，键值在整个流程内共享。
     */
    public ChainExecutor<T> withParameters(Map<String, ?> parameters) {
        if (ctx.hasError()) {
            return this;
        }
        if (parameters != null) {
            ctx.getParameters().putAll(parameters);
        }
        log("WithParameters", "参数初始化完成");
        return this;
    }

    /**
     * 产出结果前钩子，常用于埋点、收尾统计。
     *
     * <p>注意：链上步骤在方法被调用时即已执行，本钩子要到 {@code execute()} 才运行，
     * 拦不住前面已经跑过的步骤；需要前置检查请放到链首的 {@code validate} 里。
     */
    public ChainExecutor<T> onBefore(Consumer<ChainContext<T>> hook) {
        this.beforeHook = hook;
        return this;
    }

    /**
     * 执行后钩子，无论成败都会运行，且其异常不影响已产出的结果。
     */
    public ChainExecutor<T> onAfter(Consumer<ChainContext<T>> hook) {
        this.afterHook = hook;
        return this;
    }

    /**
     * 失败钩子，仅在链路失败时运行，入参为导致失败的异常（成功时为 null）。
     */
    public ChainExecutor<T> onError(BiConsumer<ChainContext<T>, Throwable> hook) {
        this.errorHook = hook;
        return this;
    }

    // ---------------------------------------------------------------- 步骤

    /**
     * 初始化业务数据。
     */
    public ChainExecutor<T> initData(T data) {
        if (ctx.hasError()) {
            return this;
        }
        ctx.setData(data);
        log("InitData", "模型初始化完成");
        return this;
    }

    /**
     * 自定义业务规则校验，规则返回 false 即失败。
     */
    public ChainExecutor<T> validate(Predicate<T> rule) {
        return validate("模型验证不通过", rule);
    }

    /**
     * 自定义业务规则校验，失败时使用指定提示语。
     */
    public ChainExecutor<T> validate(String message, Predicate<T> rule) {
        if (ctx.hasError()) {
            return this;
        }
        try {
            if (!rule.test(ctx.getData())) {
                throw new CustomValidationException(message);
            }
            log("ValidateModel", "验证通过");
        } catch (CustomValidationException ex) {
            setError(ex.getMessage());
        } catch (RuntimeException ex) {
            setError("验证异常：" + detail(ex));
        }
        return this;
    }

    /**
     * 按模型上的 Jakarta Bean Validation 注解（{@code @NotNull} / {@code @Min} 等）自动校验。
     *
     * <p>需要 classpath 上存在校验实现；数据为空时跳过本步骤。
     */
    public ChainExecutor<T> validateAnnotations() {
        if (ctx.hasError() || ctx.getData() == null) {
            return this;
        }
        try {
            String violations = AnnotationValidator.validate(ctx.getData());
            if (violations != null) {
                throw new CustomValidationException(violations);
            }
            log("ValidateAnnotations", "特性验证通过");
        } catch (CustomValidationException ex) {
            setError(ex.getMessage());
        } catch (RuntimeException ex) {
            setError("注解验证失败：" + detail(ex));
        }
        return this;
    }

    /**
     * 业务处理步骤，可读改 {@code ctx.getData()}、写 {@code ctx.getItems()}。
     *
     * <p>抛出 {@link CustomValidationException} 可按自定义提示语中断后续链路。
     */
    public ChainExecutor<T> process(Consumer<ChainContext<T>> action) {
        if (ctx.hasError()) {
            return this;
        }
        try {
            action.accept(ctx);
            log("Process", "业务逻辑处理完成");
        } catch (CustomValidationException ex) {
            setError(ex.getMessage());
        } catch (RuntimeException ex) {
            setError("处理失败：" + detail(ex));
        }
        return this;
    }

    /**
     * 事务包裹：步骤内任何异常都会中断后续链路并记录为回滚。
     *
     * <p>本类不实现事务本身——Spring 的 {@code @Transactional} 走代理，lambda 内部自调用不生效；
     * 请在 action 里写 {@code TransactionTemplate.execute(...)} 或调用被代理的 service 方法。
     */
    public ChainExecutor<T> useTransaction(Consumer<ChainContext<T>> action) {
        if (ctx.hasError()) {
            return this;
        }
        try {
            action.accept(ctx);
            log("UseTransaction", "事务逻辑执行成功（自动提交）");
        } catch (RuntimeException ex) {
            setError("事务回滚：" + detail(ex));
        }
        return this;
    }

    // ---------------------------------------------------------------- 执行

    /**
     * 汇总链路状态并产出结果，异常在这里被隔离，不会抛出到调用方。
     */
    public ChainResult<T> execute() {
        Throwable failure = null;
        try {
            if (beforeHook != null) {
                beforeHook.accept(ctx);
            }
            if (ctx.hasError()) {
                throw new CustomValidationException(ctx.getErrorMessage());
            }
            return ChainResult.success(ctx.getData(), ctx, logs, elapsedMillis());
        } catch (RuntimeException ex) {
            failure = ex;
            if (!ctx.hasError()) {
                setError(detail(ex));
            }
            return ChainResult.failure(ctx.getErrorMessage(), ctx, logs, elapsedMillis());
        } finally {
            try {
                if (ctx.hasError() && errorHook != null) {
                    errorHook.accept(ctx, failure);
                }
                if (afterHook != null) {
                    afterHook.accept(ctx);
                }
            } catch (RuntimeException ignored) {
                // 钩子异常不污染业务结果，日志里已有链路信息可供排查
            }
        }
    }

    // ---------------------------------------------------------------- 内部

    private void setError(String message) {
        ctx.markError(message);
        log("Error", message, false);
    }

    private void log(String step, String message) {
        log(step, message, true);
    }

    private void log(String step, String message, boolean ok) {
        logs.add("[" + LocalDateTime.now().format(LOG_TIME) + "] [" + caller + "] [" + step + "] "
                + (ok ? "OK" : "FAIL") + " | " + message);
    }

    private long elapsedMillis() {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    /**
     * 部分运行时异常（如 NPE）没有 message，退回类名避免日志出现 null。
     */
    private static String detail(RuntimeException ex) {
        return ex.getMessage() != null ? ex.getMessage() : ex.getClass().getName();
    }
}
