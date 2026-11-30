package com.iqduke.chain;

/**
 * 数据验证失败时抛出的受控异常。
 *
 * <p>执行器会捕获它并转成失败结果（保留原始 message），不会向外传播。
 * 业务代码在 {@code process} / {@code useTransaction} 内部主动中断链路时，推荐抛出本异常。
 */
public class CustomValidationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public CustomValidationException(String message) {
        super(message);
    }

    public CustomValidationException(String message, Throwable cause) {
        super(message, cause);
    }
}
