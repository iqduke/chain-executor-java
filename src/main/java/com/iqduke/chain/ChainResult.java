package com.iqduke.chain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 链式执行结果：成功与否、错误信息、业务数据、上下文、全链路日志与耗时。
 *
 * <p>结果对象本身不可变，{@link #getLogs()} 返回只读视图。
 *
 * @param <T> 业务数据类型
 */
public final class ChainResult<T> {

    private final boolean success;
    private final String errorMessage;
    private final T data;
    private final ChainContext<T> context;
    private final List<String> logs;
    private final long elapsedMillis;

    private ChainResult(boolean success, String errorMessage, T data, ChainContext<T> context,
                        List<String> logs, long elapsedMillis) {
        this.success = success;
        this.errorMessage = errorMessage == null ? "" : errorMessage;
        this.data = data;
        this.context = context;
        this.logs = Collections.unmodifiableList(new ArrayList<>(logs));
        this.elapsedMillis = elapsedMillis;
    }

    public static <T> ChainResult<T> success(T data, ChainContext<T> context, List<String> logs, long elapsedMillis) {
        return new ChainResult<>(true, "", data, context, logs, elapsedMillis);
    }

    public static <T> ChainResult<T> failure(String errorMessage, ChainContext<T> context, List<String> logs,
                                             long elapsedMillis) {
        return new ChainResult<>(false, errorMessage, null, context, logs, elapsedMillis);
    }

    public boolean isSuccess() {
        return success;
    }

    /**
     * 失败原因，成功时为空串。
     */
    public String getErrorMessage() {
        return errorMessage;
    }

    /**
     * 业务数据。失败时为 null，成功时为最后一个步骤加工后的对象；未调用 initData 时也可能是 null。
     */
    public T getData() {
        return data;
    }

    /**
     * 执行上下文，用于读取跨步骤共享的 items 与 parameters。
     */
    public ChainContext<T> getContext() {
        return context;
    }

    public List<String> getLogs() {
        return logs;
    }

    public long getElapsedMillis() {
        return elapsedMillis;
    }
}
