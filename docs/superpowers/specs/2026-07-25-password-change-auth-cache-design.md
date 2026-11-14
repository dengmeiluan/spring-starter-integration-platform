# 修改密码后认证缓存失效设计

## 背景

首次登录用户修改密码时，`SysUserMapper.updatePassword` 会把数据库中的
`password_reset_required` 更新为 `0`。页面随后调用 `loadProfile()`，但
`AuthServiceImpl.info()` 读取的是登录时写入 `JwtAuthCacheService` 的旧
`LoginUser`，其中该字段仍为 `1`。路由守卫因此会把已经导航到
`/dashboard` 的用户再次送回 `/change-password`。

现场证据显示修改密码接口、审计写入、用户信息接口和路由接口均返回
HTTP 200，数据库标志也已更新为 `0`；问题仅存在于认证缓存一致性。

## 目标

- 修改密码成功后，当前用户的认证缓存立即失效。
- 下一次认证请求从数据库重新加载用户并写入最新缓存。
- 保持现有前端 `loadProfile()` 和路由守卫行为不变。
- 只在密码更新成功后失效缓存，数据库更新失败时不改变缓存。

## 非目标

- 不修改 JWT、在线会话、单点登录或密码校验规则。
- 不让 `/auth/info` 每次固定回源数据库。
- 不增加前端本地绕过或延时跳转逻辑。
- 不处理飞书弹窗兼容问题。

## 设计

向 `AuthServiceImpl` 注入现有的 `JwtAuthCacheService`。在
`userMapper.updatePassword(...)` 成功返回后调用
`jwtAuthCacheService.evictByUserId(user.getId())`。

下一次 `/auth/info` 请求经过 `JwtAuthFilter` 时无法命中旧缓存，便通过
`UserDetailsServiceImpl` 按用户名重新查询数据库，得到
`password_reset_required=0` 的 `SysUser`，再写入新缓存。前端
`loadProfile()` 随即把 Zustand 中的 `passwordResetRequired` 更新为
`false`，路由守卫允许进入 `/dashboard`。

## 测试

新增 `AuthServiceImplTest`，构造带有 `passwordResetRequired=1` 的当前
`LoginUser`，调用 `changePassword()` 后按顺序验证：

1. 密码先被编码并写入用户表；
2. 用户表更新后调用 `JwtAuthCacheService.evictByUserId(userId)`。

测试必须先在当前实现下以“未调用缓存失效”失败，再以最小实现通过。

## 验证与发布

- 运行 `AuthServiceImplTest`。
- 运行后端完整测试和编译。
- 提交到 `codex/infrastructure-tools`。
- 合入 `codex/infrastructure-validation`，不合入 `master`。
- 重启 dev 后端。
- 在应用内浏览器重新修改测试账号密码，确认进入 `/dashboard`，再继续
  基础设施多环境检索 E2E。
