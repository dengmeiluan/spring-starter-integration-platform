# Password Change Auth Cache Invalidation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ensure a successful first-login password change invalidates stale JWT authentication data so the user can leave `/change-password` immediately.

**Architecture:** Keep the database as the source of truth and reuse the existing `JwtAuthCacheService.evictByUserId` operation. `AuthServiceImpl` evicts authentication cache only after the password update succeeds; the next authenticated request reloads the user through `JwtAuthFilter` and `UserDetailsServiceImpl`.

**Tech Stack:** Java 8, Spring Boot 2.7, Spring Security, JUnit 5, Mockito, Maven

---

### Task 1: Invalidate authentication cache after password change

**Files:**
- Create: `backend/src/test/java/com/quotehub/admin/service/impl/AuthServiceImplTest.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/impl/AuthServiceImpl.java`

- [ ] **Step 1: Write the failing test**

Create `AuthServiceImplTest` with mocked constructor dependencies and the following behavior test:

```java
@Test
void changePasswordEvictsAuthenticationCacheAfterDatabaseUpdate() {
    SysUser user = new SysUser();
    user.setId(56L);
    user.setUsername("codex_e2e");
    user.setStatus(1);
    user.setPasswordResetRequired(1);
    LoginUser loginUser = new LoginUser(user, Collections.<String>emptyList());
    SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(
                    loginUser, null, loginUser.getAuthorities()));
    when(passwordEncoder.encode("Another-Local-Password-789"))
            .thenReturn("{bcrypt}encoded");

    ChangePasswordRequest request = new ChangePasswordRequest();
    request.setNewPassword("Another-Local-Password-789");

    service.changePassword(request);

    InOrder inOrder = inOrder(userMapper, jwtAuthCacheService);
    inOrder.verify(userMapper).updatePassword(56L, "{bcrypt}encoded");
    inOrder.verify(jwtAuthCacheService).evictByUserId(56L);
}
```

Use `@AfterEach` to call `SecurityContextHolder.clearContext()` so authentication does not leak between tests.

- [ ] **Step 2: Run the focused test and confirm RED**

Run:

```powershell
cd backend
mvn -q -Dtest=AuthServiceImplTest test
```

Expected: the test fails because `JwtAuthCacheService.evictByUserId(56L)` was not invoked.

- [ ] **Step 3: Implement the minimal backend change**

Add `JwtAuthCacheService` to the imports, fields, and constructor of `AuthServiceImpl`. Update `changePassword` to invalidate only after the mapper call succeeds:

```java
userMapper.updatePassword(user.getId(), passwordEncoder.encode(request.getNewPassword()));
jwtAuthCacheService.evictByUserId(user.getId());
```

- [ ] **Step 4: Run focused and regression verification**

Run:

```powershell
cd backend
mvn -q -Dtest=AuthServiceImplTest test
mvn -q test
mvn -q -DskipTests compile
```

Expected: all commands exit with code `0`; the focused test verifies mapper update before cache eviction.

- [ ] **Step 5: Commit the fix**

```powershell
git add docs/superpowers/specs/2026-07-25-password-change-auth-cache-design.md `
  docs/superpowers/plans/2026-07-25-password-change-auth-cache.md `
  backend/src/test/java/com/quotehub/admin/service/impl/AuthServiceImplTest.java `
  backend/src/main/java/com/quotehub/admin/service/impl/AuthServiceImpl.java
git commit -m "fix: refresh auth state after password change"
```

### Task 2: Validate the fix in the temporary integration branch

**Files:**
- Modify through merge only: `codex/infrastructure-validation`

- [ ] **Step 1: Merge the feature branch into validation**

Run from the validation worktree:

```powershell
git merge --no-ff codex/infrastructure-tools -m "merge: refresh auth state after password change"
```

Expected: merge succeeds without touching `master`.

- [ ] **Step 2: Re-run validation branch checks**

Run:

```powershell
cd backend
mvn -q -Dtest=AuthServiceImplTest test
mvn -q -DskipTests compile
```

Expected: both commands exit with code `0`.

- [ ] **Step 3: Restart dev and perform browser E2E**

Restart the validation backend with `SPRING_PROFILES_ACTIVE=dev`, then use the in-app browser at `http://localhost:5173/quotehub/`. Re-submit a different private password, confirm the URL becomes `/dashboard`, and continue the infrastructure multi-environment search E2E.
