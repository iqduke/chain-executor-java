package com.iqduke.chain;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 贯穿整条链的执行上下文。
 *
 * <p>{@code data} 是被加工的业务模型；{@code parameters} 是链路入参；
 * {@code items} 用于跨步骤共享临时数据；{@code services} 对应 .NET 版的 IServiceProvider。
 *
 * <p>除 {@code parameters} 外均为普通 Map，执行器实例不是线程安全的，请在单个线程内串完一条链。
 *
 * @param <T> 业务数据类型
 */
public final class ChainContext<T> {

    private T data;
    private final Map<String, Object> parameters = new ConcurrentHashMap<>();
    private final Map<String, Object> items = new LinkedHashMap<>();
    private final Map<Class<?>, Object> services = new LinkedHashMap<>();
    private boolean hasError;
    private String errorMessage = "";

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }

    public Map<String, Object> getParameters() {
        return parameters;
    }

    public Map<String, Object> getItems() {
        return items;
    }

    /**
     * 读取注册进上下文的服务，未注册时返回空 Optional。
     */
    public <S> Optional<S> getService(Class<S> type) {
        return Optional.ofNullable(type.cast(services.get(type)));
    }

    <S> void putService(Class<S> type, S service) {
        services.put(type, service);
    }

    public boolean hasError() {
        return hasError;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    void markError(String message) {
        this.hasError = true;
        this.errorMessage = message;
    }
}
