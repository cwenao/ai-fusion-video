package com.stonewu.fusion.service.ai.codex;

import com.stonewu.fusion.common.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@EnabledOnOs({OS.LINUX, OS.MAC})
class CodexCliRuntimeTests {
    @TempDir
    Path work;

    /** 区分未启用、安装缺失、未登录和可用。只有可用的 CLI 可供快速添加。 */
    @Test
    void discoverySeparatesDeploymentInstallationAndLogin() throws Exception {
        String executable = fixture("""
                case "$1" in
                  --version) printf 'codex-cli 0.176.0\n' ;;
                  -c) test -e "$0.ready" ;;
                esac
                """);
        var enabled = new AtomicBoolean(false);
        var runtime = new CodexCliRuntime(enabled::get, executable, work);
        assertThat(runtime.discover().status()).isEqualTo("disabled");
        enabled.set(true);
        assertThat(new CodexCliRuntime(enabled::get, work.resolve("missing").toString(), work).discover().status())
                .isEqualTo("missing");
        assertThat(runtime.discover().status()).isEqualTo("login_required");
        Files.createFile(Path.of(executable + ".ready"));
        assertThat(runtime.discover()).isEqualTo(new CodexCliRuntime.Discovery("ready", "0.176.0", "可添加为文本模型"));
        enabled.set(false);
        assertThat(runtime.discover().status()).isEqualTo("disabled");
        assertThatThrownBy(() -> runtime.complete("prompt", null)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("通用设置");
    }

    /** 提示词包含 CLI 参数和换行时仍通过 stdin 传递；非零退出不能伪装为文本结果。 */
    @Test
    void execPassesTheWholePromptThroughStdin() throws Exception {
        String executable = fixture("""
                if [ "$1" != exec ]; then
                  exit 2
                fi
                for arg in "$@"; do
                  case "$arg" in
                    *UNTRUSTED*) exit 3 ;;
                  esac
                done
                cat
                test ! -e "$0.fail"
                """);
        var runtime = new CodexCliRuntime(() -> true, executable, work);
        assertThat(runtime.complete("--UNTRUSTED\n第二行", null)).isEqualTo("--UNTRUSTED\n第二行");
        Files.createFile(Path.of(executable + ".fail"));
        assertThatThrownBy(() -> runtime.complete("prompt", null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Codex 请求失败");
    }

    /** 取消正在等待响应的请求后，CLI 进程必须及时退出。 */
    @Test
    void interruptedRequestStopsTheProcess() throws Exception {
        String executable = fixture("""
                printf '%s\n' "$$" > "$0.pid"
                exec sleep 30
                """);
        var pidFile = Path.of(executable + ".pid");
        var runtime = new CodexCliRuntime(() -> true, executable, work);
        try (var worker = Executors.newSingleThreadExecutor()) {
            var call = worker.submit(() -> runtime.complete("prompt", null));
            try {
                await().atMost(Duration.ofSeconds(3))
                        .until(() -> Files.exists(pidFile) && Files.size(pidFile) > 0);
                long pid = Long.parseLong(Files.readString(pidFile).trim());
                assertThat(call.cancel(true)).isTrue();
                await().atMost(Duration.ofSeconds(3))
                        .until(() -> ProcessHandle.of(pid).filter(ProcessHandle::isAlive).isEmpty());
            } finally {
                call.cancel(true);
            }
        }
    }

    private String fixture(String script) throws Exception {
        var executable = Files.writeString(work.resolve("codex"), "#!/bin/sh\n" + script);
        Files.setPosixFilePermissions(executable, PosixFilePermissions.fromString("rwx------"));
        return executable.toString();
    }
}
