# example-spring-boot-starter（模板）

**这是拷贝源，不是可用的 starter。** 新增 starter 时：

1. 把本目录拷成 `<你的名字>-spring-boot-starter/`（目录名 = artifactId）
2. 改 `pom.xml`：`groupId` / `artifactId` / `version` / `name` / `description`
3. 改包名 `io.github.dengmeiluan.example` → 你的包名，类名同步
4. 改 `src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` 里的全限定类名
5. 删掉 `ExampleService` 占位实现，写你真正的组件
6. 重写本 README（用途、接入方式、宿主需自备什么、配置项）

约定见仓根 [CONTRIBUTING.md](../CONTRIBUTING.md)。

## 坐标与父 POM

- 父 POM：`org.springframework.boot:spring-boot-starter-parent:3.4.13`（Maven Central，公共可构建）
- Java 基线：21
- 组坐标：`io.github.dengmeiluan.*`
- 版本形态：`x.y.z.RELEASE`
- 部署目标：默认 GitHub Packages，`-Ddeploy.repository.id/name/url` 可改到任意 Maven 仓库

## 验证骨架可用

```bash
mvn clean package
unzip -l target/example-spring-boot-starter-1.0.0.RELEASE.jar | grep -c "BOOT-INF/"
```

第一条 `BUILD SUCCESS` 即骨架完好；第二条必须输出 **0**（库 jar 不能是 fat jar）。
