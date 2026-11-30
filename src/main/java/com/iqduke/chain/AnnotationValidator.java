package com.iqduke.chain;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import java.util.Set;
import java.util.stream.Collectors;

/**
 * Jakarta Bean Validation 桥接。
 *
 * <p>独立成类是为了让核心链路在没有校验实现（未引入 hibernate-validator）时依然可用：
 * 只有 {@code validateAnnotations()} 被真正调用才会触发本类加载和 ValidatorFactory 初始化。
 */
final class AnnotationValidator {

    private AnnotationValidator() {
    }

    private static final class Holder {
        private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
        private static final Validator VALIDATOR = FACTORY.getValidator();
    }

    /**
     * @return 违反约束的描述（属性名 + 约束自带的 message，按属性名排序）；通过校验时返回 null
     */
    static <T> String validate(T target) {
        Set<ConstraintViolation<T>> violations = Holder.VALIDATOR.validate(target);
        if (violations.isEmpty()) {
            return null;
        }
        return violations.stream()
                .map(v -> v.getPropertyPath() + " " + v.getMessage())
                .sorted()
                .collect(Collectors.joining(" | "));
    }
}
