package com.stonewu.fusion.service.ai.codex;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.controller.ai.LocalAgentController;
import com.stonewu.fusion.controller.system.SystemConfigController;
import com.stonewu.fusion.entity.system.SystemConfig;
import com.stonewu.fusion.mapper.system.SystemConfigMapper;
import com.stonewu.fusion.security.SecurityUserDetails;
import com.stonewu.fusion.service.system.PresetArtStyleResourceResolver;
import com.stonewu.fusion.service.system.SystemConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import org.springframework.transaction.support.TransactionOperations;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@EnabledOnOs({OS.LINUX, OS.MAC})
class CodexLoginServiceTests {
    @TempDir
    Path work;
    private Path home;
    private Path cli;
    private CodexCliRuntime runtime;
    private CodexLoginService service;

    @BeforeEach
    void setup() throws Exception {
        signIn(11L, "ADMIN");
        home = work.resolve("credentials");
        cli = work.resolve("codex");
        Files.writeString(cli, """
                #!/bin/sh
                set -eu
                case "$*" in
                  --version) echo 'codex-cli 0.177.4'; exit 0 ;;
                  *'cli_auth_credentials_store="file"'*'login status') test -e "$CODEX_HOME/auth.json"; exit ;;
                  *'cli_auth_credentials_store="file"'*'logout') rm "$CODEX_HOME/auth.json"; exit ;;
                  *'cli_auth_credentials_store="file"'*'app-server --listen stdio://') ;;
                  *) exit 2 ;;
                esac
                read -r init
                echo '{"id":1,"result":{}}'
                read -r initialized
                read -r start
                case "$start" in
                  *chatgptDeviceCode*) ;;
                  *) exit 3 ;;
                esac
                echo '{"method":"remoteControl/status/changed","params":{}}'
                url=https://auth.openai.com/codex/device
                if test -e "$CODEX_HOME/bad-url"; then
                  url=https://invalid.example/device
                fi
                echo "$$" > "$CODEX_HOME/pid"
                echo '{"id":2,"result":{"type":"chatgptDeviceCode","loginId":"session-'$$'","verificationUrl":"'$url'","userCode":"ABCD-12345","private":"not-for-client"}}'
                echo '{"method":"account/login/completed","params":{"loginId":"another","success":true}}'
                while ! test -f "$CODEX_HOME/finish"; do
                  sleep 0.05
                done
                if test -e "$CODEX_HOME/approve"; then
                  touch "$CODEX_HOME/auth.json"
                fi
                echo '{"method":"account/login/completed","params":{"loginId":"session-'$$'","success":true}}'
                read -r end
                """);
        Files.setPosixFilePermissions(cli, PosixFilePermissions.fromString("rwx------"));
        runtime = new CodexCliRuntime(() -> true, cli.toString(), home);
        service = new CodexLoginService(runtime, new ObjectMapper());
    }

    @AfterEach
    void cleanup() {
        service.shutdown();
        SecurityContextHolder.clearContext();
    }

    /** 只有 CLI 写入并能重新读取凭据才算授权成功。重建后端仍能使用同一凭据，退出后清除。 */
    @Test
    void loginSurvivesRestartAndLogoutClearsTheSameHome() throws Exception {
        var code = service.start();
        assertThat(code.verificationUrl()).isEqualTo("https://auth.openai.com/codex/device");
        assertThat(code.userCode()).isEqualTo("ABCD-12345");
        assertThat(service.start()).isEqualTo(code);
        assertThat(service.status(code.loginId()).status()).isEqualTo("pending");
        Files.createFile(home.resolve("approve"));
        Files.createFile(home.resolve("finish"));
        awaitStatus(code, "ready");
        var restarted = new CodexCliRuntime(() -> true, cli.toString(), home);
        assertThat(restarted.discover().status()).isEqualTo("ready");
        assertThatThrownBy(service::start).isInstanceOf(BusinessException.class).hasMessageContaining("已登录");
        assertThat(service.logout().status()).isEqualTo("login_required");
        assertThat(restarted.discover().status()).isEqualTo("login_required");
    }

    /** 其他管理员和共享卷的第二个后端均不能接管登录或在授权期间清除凭据。 */
    @Test
    void pendingLoginIsPrivateAndCancellationReleasesTheVolume() throws Exception {
        var code = service.start();
        long pid = Long.parseLong(Files.readString(home.resolve("pid")).trim());
        signIn(22L, "ADMIN");
        assertThatThrownBy(service::start).isInstanceOf(BusinessException.class).hasMessageContaining("其他登录");
        assertThatThrownBy(() -> service.status(code.loginId())).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.cancel(code.loginId())).isInstanceOf(BusinessException.class);
        var concurrent = new CodexLoginService(runtime, new ObjectMapper());
        try {
            assertThatThrownBy(concurrent::start).isInstanceOf(BusinessException.class).hasMessageContaining("其他登录");
            assertThatThrownBy(concurrent::logout).isInstanceOf(BusinessException.class).hasMessageContaining("其他登录");
            signIn(11L, "ADMIN");
            assertThat(service.cancel(code.loginId()).status()).isEqualTo("canceled");
            assertThat(ProcessHandle.of(pid).filter(ProcessHandle::isAlive)).isEmpty();
            var next = concurrent.start();
            assertThat(next.loginId()).isNotEqualTo(code.loginId());
            assertThatThrownBy(() -> concurrent.cancel(code.loginId())).isInstanceOf(BusinessException.class);
            assertThat(concurrent.status(next.loginId()).status()).isEqualTo("pending");
        } finally {
            concurrent.shutdown();
        }
    }

    /** 设备码过期会回收等待进程。CLI 宣称成功但凭据不可用时，不可向页面报告已登录。 */
    @Test
    void timeoutAndUnpersistedLoginNeverReportReady() throws Exception {
        service = new CodexLoginService(runtime, new ObjectMapper(), Duration.ofMillis(200));
        var code = service.start();
        awaitStatus(code, "expired");
        Files.createFile(home.resolve("finish"));
        var retry = service.start();
        awaitStatus(retry, "failed");
    }

    /** 外部协议响应不能向页面注入任意跳转地址、CLI 错误原文或私有字段。 */
    @Test
    void rejectsUntrustedDeviceUrlAndDoesNotLeakProtocolData() throws Exception {
        Files.createDirectories(home);
        Files.createFile(home.resolve("bad-url"));
        assertThatThrownBy(service::start).isInstanceOf(BusinessException.class)
                .hasMessageNotContaining("invalid.example").hasMessageNotContaining("ABCD").hasMessageNotContaining("not-for-client");
        Files.delete(home.resolve("bad-url"));
        var controller = new LocalAgentController(mock(CodexLocalAgentService.class), service);
        var response = controller.startLogin();
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        assertThat(new ObjectMapper().writeValueAsString(response.getBody())).doesNotContain("not-for-client");
    }

    /** 关闭开关后，直接请求登录和退出接口也不能创建或修改凭据。 */
    @Test
    void disabledDeploymentDoesNotTouchTheLoginDirectory() {
        service = new CodexLoginService(new CodexCliRuntime(() -> false, cli.toString(), home), new ObjectMapper());
        assertThatThrownBy(service::start).isInstanceOf(BusinessException.class).hasMessageContaining("启用");
        assertThatThrownBy(service::logout).isInstanceOf(BusinessException.class).hasMessageContaining("启用");
        assertThat(home).doesNotExist();
    }

    @Configuration
    @EnableMethodSecurity
    static class MethodSecurity {
    }

    /** 从通用设置关闭时，正在等待授权的进程必须退出，之后也不能复用尚未过期的设备码。 */
    @Test
    void onlyAdminCanEnableDiscoveryAndDisablingCancelsPendingLogin() throws Exception {
        var mapper = mock(SystemConfigMapper.class);
        var saved = new AtomicReference<SystemConfig>();
        when(mapper.selectOne(any())).thenAnswer(call -> saved.get());
        when(mapper.insert(any(SystemConfig.class))).thenAnswer(call -> {
            saved.set(call.getArgument(0));
            return 1;
        });
        var settings = new SystemConfigService(mapper, new PresetArtStyleResourceResolver(), null,
                new CredentialCipher("", false), TransactionOperations.withoutTransaction());
        runtime = new CodexCliRuntime(settings::isLocalAgentEnabled, cli.toString(), home);
        service = new CodexLoginService(runtime, new ObjectMapper());
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(MethodSecurity.class, SystemConfigController.class);
            context.registerBean(SystemConfigService.class, () -> settings);
            context.registerBean(CodexLoginService.class, () -> service);
            context.refresh();
            var controller = context.getBean(SystemConfigController.class);
            var enable = Map.of("local_agent_enabled", "true");
            signIn(23L, "USER");
            assertThatThrownBy(() -> controller.save(enable, List.of())).isInstanceOf(AccessDeniedException.class);
            assertThat(runtime.discover().status()).isEqualTo("disabled");
            signIn(11L, "ADMIN");
            controller.save(enable, List.of());
            assertThat(runtime.discover().status()).isEqualTo("login_required");
            var code = service.start();
            long pid = Long.parseLong(Files.readString(home.resolve("pid")).trim());
            controller.save(Map.of("local_agent_enabled", "false"), List.of());
            assertThat(ProcessHandle.of(pid).filter(ProcessHandle::isAlive)).isEmpty();
            assertThat(service.status(code.loginId()).status()).isEqualTo("canceled");
            assertThatThrownBy(service::start).isInstanceOf(BusinessException.class).hasMessageContaining("通用设置");
        }
    }

    /** 使用 Spring 权限代理验证普通用户无法从登录管理接口获得设备码或更改共享账号。 */
    @Test
    void onlyAdminsCanManageCodexLogin() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(MethodSecurity.class, LocalAgentController.class);
            context.registerBean(CodexLoginService.class, () -> service);
            context.registerBean(CodexLocalAgentService.class, () -> mock(CodexLocalAgentService.class));
            context.refresh();
            var controller = context.getBean(LocalAgentController.class);
            var id = controller.startLogin().getBody().getData().loginId();
            signIn(23L, "USER");
            assertThatThrownBy(controller::startLogin).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.loginStatus(id)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.cancelLogin(id)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(controller::logout).isInstanceOf(AccessDeniedException.class);
        }
    }

    private void awaitStatus(CodexLoginService.DeviceCode code, String status) {
        await().pollInSameThread().atMost(Duration.ofSeconds(4)).untilAsserted(() ->
                assertThat(service.status(code.loginId()).status()).isEqualTo(status));
    }

    private void signIn(long userId, String role) {
        var user = new SecurityUserDetails(userId, "tester", "unused", 1, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role)));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }
}
