# chain-executor

链式业务执行框架（Java 版），移植自 [ChainExecutor.Solution](https://github.com/iqduke/ChainExecutor.Solution) 的 `ChainExecutor.NetCoreApp` v2.0。

把「初始化 → 校验 → 处理 → 事务」写成一条声明式调用链：任一步失败只记录错误并中断后续步骤，异常不外抛，最终由 `execute()` 汇总成带耗时和全链路日志的结果对象。

## 引入

未发布到中央仓库。先在本仓库目录执行 `mvn clean install`（见下方「构建」）安装到本地仓库，再引入：

```xml
<dependency>
    <groupId>com.iqduke</groupId>
    <artifactId>chain-executor</artifactId>
    <version>1.0.0</version>
</dependency>
```

核心链路只依赖 JDK。只有调用 `validateAnnotations()` 时才需要 Jakarta Bean Validation 实现（Spring Boot 加 `spring-boot-starter-validation` 即可，Boot 3.3 对应的 `jakarta.validation-api:3.0.2` 已按 `optional` 声明，不会强推给下游）。

## 用法

```java
ChainResult<UserCreateModel> result = new ChainExecutor<UserCreateModel>()
        // 链路入参
        .withParameters(Map.of("operator", "admin"))
        // 初始化业务模型
        .initData(new UserCreateModel(1, "张三", 17))
        // 按 @NotNull / @Min / @Max 自动校验
        .validateAnnotations()
        // 自定义业务规则
        .validate("用户名不能为空", m -> m.getUsername() != null && !m.getUsername().isBlank())
        // 业务处理，items 用于跨步骤共享数据
        .process(ctx -> {
            ctx.getData().setUsername("【正式用户】" + ctx.getData().getUsername());
            ctx.getItems().put("BusinessStep", "用户信息格式化完成");
        })
        // 事务包裹
        .useTransaction(ctx -> repository.save(ctx.getData()))
        // 失败钩子
        .onError((ctx, ex) -> log.warn("创建用户失败", ex))
        .execute();

if (!result.isSuccess()) {
    throw new CustomValidationException(result.getErrorMessage());
}
```

实际输出（age=17 触发校验失败 / age=20 正常通过）：

```text
===== age=17 =====
业务执行失败：age 年龄必须≥18
数据：null
耗时：571 ms
----- 执行日志 -----
[2026-11-30 11:29:28.353] [Demo.run] [ChainExecutor] OK | 链式执行器初始化完成（已捕获调用方信息）
[2026-11-30 11:29:28.366] [Demo.run] [WithParameters] OK | 参数初始化完成
[2026-11-30 11:29:28.366] [Demo.run] [InitData] OK | 模型初始化完成
[2026-11-30 11:29:28.885] [Demo.run] [Error] FAIL | age 年龄必须≥18

===== age=20 =====
业务执行成功
数据：【正式用户】张三
----- 执行日志 -----
[2026-11-30 11:29:28.899] [Demo.run] [ValidateAnnotations] OK | 特性验证通过
[2026-11-30 11:29:28.900] [Demo.run] [ValidateModel] OK | 验证通过
[2026-11-30 11:29:28.900] [Demo.run] [Process] OK | 业务逻辑处理完成
[2026-11-30 11:29:28.900] [Demo.run] [UseTransaction] OK | 事务逻辑执行成功（自动提交）
```

日志第三段 `[Demo.run]` 是构造执行器时的调用方 `类.方法`，由 `StackWalker` 捕获，多段流程共用时可直接区分是谁发起的。

## API

| 方法 | 说明 |
|------|------|
| `initData(T)` | 装载业务模型 |
| `withParameters(Map)` | 写入链路入参，`ConcurrentHashMap` 存储 |
| `withService(Class<S>, S)` | 注册服务，步骤内 `ctx.getService(type)` 取用 |
| `validate(Predicate<T>)` / `validate(String, Predicate<T>)` | 自定义规则，失败的提示语可指定 |
| `validateAnnotations()` | 按模型上的 Bean Validation 注解校验 |
| `process(Consumer<ChainContext<T>>)` | 业务处理；抛 `CustomValidationException` 可按自定义提示语中断 |
| `useTransaction(Consumer<ChainContext<T>>)` | 事务包裹，异常即记录为回滚并中断链路 |
| `onBefore` / `onAfter` / `onError` | AOP 式钩子，均在 `execute()` 内运行；`onAfter` 成败都跑且其异常不污染结果 |
| `execute()` | 产出 `ChainResult`：`isSuccess` / `getErrorMessage` / `getData` / `getContext` / `getLogs` / `getElapsedMillis` |

## 与 .NET 版的差异

- **暂不提供异步**。.NET 的 `InitDataAsync(...).ProcessAsync(...)` 靠 `Task<ChainExecutor<T>>` 才能连写；Java 侧 `CompletableFuture` 串不起来，硬凑只能逐步 `join()` 阻塞线程。后续若要做，方向是异步链独立成 `AsyncChainExecutor`，而不是在同步类上混返回 `CompletableFuture` 的方法。
- **DataAnnotation → Jakarta Bean Validation**。`Validator.TryValidateObject` 对应 `Validator.validate`，注解换成 `@NotNull` / `@Min` / `@Max`；错误信息带上属性名（`age 年龄必须≥18`）。`ValidatorFactory` 静态懒加载，首次调用有初始化开销，之后复用。
- **`useTransaction` 不做真的事务**。.NET 版同样只是个日志壳；Java 里 `@Transactional` 依赖代理，lambda 内部自调用不走代理，要真回滚请在 action 内用 `TransactionTemplate.execute(...)` 或调用被代理的 service 方法，本类负责把异常转成链路失败。
- **`IServiceProvider` → 显式注册**。独立制品不绑 Spring，`withService` / `getService` 用类型做键；接 Spring 时直接 `@Autowired` 到调用方，`withService` 留给需要传局部对象的场景。
- **`ChainResult` 额外暴露 `getContext()`**。`items` 里的跨步骤数据在执行结束后可读，否则调用方拿不到。
- **泛型无 `where TData : class, new()`**。JVM 泛型没有对应约束，`getData()` 允许为 null（失败时恒为 null）。

## 注意事项

- 步骤在方法被调用时就即时执行，`execute()` 只做汇总；`onBefore` 因此拦不住前面已跑过的步骤，前置检查请放链首的 `validate`。
- 执行器实例非线程安全，一条链一个实例，不要复用或跨线程共享。
- 失败即短路：错误产生后所有后续步骤直接跳过，`execute()` 保留第一条错误信息。
- 钩子里不要再抛业务异常，`onAfter` / `onError` 的异常会被吞掉。

## 构建

```bash
mvn clean install          # 产出 jar 并安装到本地仓库
mvn test                   # 跑 7 个用例（含真实 Hibernate Validator 校验）
```

## 许可

Apache-2.0，与上游 .NET 版一致，见 [LICENSE](LICENSE)。
