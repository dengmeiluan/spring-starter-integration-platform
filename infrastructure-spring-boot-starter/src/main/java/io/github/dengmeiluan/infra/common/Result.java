package io.github.dengmeiluan.infra.common;

/**
 * 与 quotehub com.quotehub.admin.common.Result 契约一致：字段名、静态工厂签名零改动。
 * 原类用 Lombok（@Data/@NoArgsConstructor/@AllArgsConstructor）生成访问器，
 * 本仓 classpath 无 Lombok，等价手写展开（不含 equals/hashCode/toString）。
 */
public class Result<T> {

    private int code;
    private String message;
    private T data;

    public Result() {
    }

    public Result(int code, String message, T data) {
        this.code = code;
        this.message = message;
        this.data = data;
    }

    public int getCode() {
        return code;
    }

    public void setCode(int code) {
        this.code = code;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }

    public static <T> Result<T> ok() {
        return new Result<T>(200, "操作成功", null);
    }

    public static <T> Result<T> ok(T data) {
        return new Result<T>(200, "操作成功", data);
    }

    public static <T> Result<T> fail(String message) {
        return new Result<T>(500, message, null);
    }

    public static <T> Result<T> fail(int code, String message) {
        return new Result<T>(code, message, null);
    }
}
