package com.stonewu.fusion.service.ai.codex;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.security.SecurityUtils;
import com.stonewu.fusion.service.system.SystemConfigService.LocalAgentDisabled;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** 每个后端运行账号只有一份凭据。发起人可重复获取当前设备码，其他管理员不能接管授权。 */
@Slf4j
@Service
@Transactional(propagation = Propagation.NEVER)
public class CodexLoginService {
    private final CodexCliRuntime runtime;
    private final ObjectMapper json;
    private final Duration loginTimeout;
    private Attempt active;
    private Finished last;

    @Autowired
    public CodexLoginService(CodexCliRuntime runtime, ObjectMapper json) {
        this(runtime, json, Duration.ofMinutes(15));
    }

    CodexLoginService(CodexCliRuntime runtime, ObjectMapper json, Duration loginTimeout) {
        this.runtime = runtime;
        this.json = json;
        this.loginTimeout = loginTimeout;
    }

    public DeviceCode start() {
        Attempt attempt = begin(SecurityUtils.requireCurrentUserId());
        try {
            return attempt.code.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(503, "登录请求已中断，请重新检测");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof BusinessException error) {
                throw error;
            }
            throw new BusinessException(502, "无法获取设备码，请检查后端网络与 Codex 安装后重试");
        }
    }

    private synchronized Attempt begin(long owner) {
        if (active != null) {
            if (active.owner != owner) {
                throw busy();
            }
            runtime.requireEnabled();
            return active;
        }
        active = new Attempt(owner);
        active.worker.start();
        return active;
    }

    public synchronized LoginStatus status(String loginId) {
        long owner = SecurityUtils.requireCurrentUserId();
        if (active != null && active.matches(owner, loginId)) {
            return new LoginStatus("pending");
        }
        if (last != null && last.owner() == owner && last.loginId().equals(loginId)) {
            return last.status();
        }
        throw new BusinessException(404, "登录请求已失效，请重新检测");
    }

    public LoginStatus cancel(String loginId) {
        Thread worker;
        synchronized (this) {
            LoginStatus current = status(loginId);
            if (!"pending".equals(current.status())) {
                return current;
            }
            worker = active.worker;
        }
        stop(worker);
        return status(loginId);
    }

    public synchronized CodexCliRuntime.Discovery logout() {
        if (active != null) {
            throw busy();
        }
        try (var channel = openLockFile(); var ignored = lock(channel)) {
            runtime.logout();
            var result = runtime.discover();
            if (!"login_required".equals(result.status())) {
                throw new BusinessException(502, "无法确认已退出 Codex，请重新检测");
            }
            last = null;
            return result;
        } catch (IOException e) {
            throw directoryError();
        }
    }

    @PreDestroy
    @EventListener(LocalAgentDisabled.class)
    public void shutdown() {
        Thread worker;
        synchronized (this) {
            if (active == null) {
                return;
            }
            worker = active.worker;
        }
        stop(worker);
    }

    private void stop(Thread worker) {
        worker.interrupt();
        try {
            worker.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(503, "取消登录请求已中断，请重新检测");
        }
    }

    // 共享同一凭据卷的后端在容器切换期间也不能并行写入登录信息。
    private FileChannel openLockFile() {
        runtime.requireEnabled();
        try {
            Path home = Files.createDirectories(runtime.getCodexHome());
            return FileChannel.open(home.resolve(".fusion-login.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        } catch (IOException e) {
            throw directoryError();
        }
    }

    private FileLock lock(FileChannel channel) throws IOException {
        try {
            var lock = channel.tryLock();
            if (lock == null) {
                throw busy();
            }
            return lock;
        } catch (OverlappingFileLockException e) {
            throw busy();
        }
    }

    private BusinessException busy() {
        return new BusinessException(409, "Codex 正在处理其他登录操作，请稍后重新检测");
    }

    private BusinessException directoryError() {
        return new BusinessException(503, "无法访问 Codex 登录目录，请检查后端目录权限");
    }

    private final class Attempt {
        private final long owner;
        private final CompletableFuture<DeviceCode> code = new CompletableFuture<>();
        private final Thread worker = Thread.ofVirtual().unstarted(this::run);

        private Attempt(long owner) {
            this.owner = owner;
        }

        private boolean matches(long user, String loginId) {
            return user == owner && code.isDone() && code.resultNow().loginId().equals(loginId);
        }

        private void run() {
            String status = "failed";
            Exception failure = null;
            try (var channel = openLockFile(); var ignored = lock(channel)) {
                var discovery = runtime.discover();
                if (!"login_required".equals(discovery.status())) {
                    throw new BusinessException(409, "ready".equals(discovery.status())
                            ? "Codex 已登录，请重新检测" : discovery.message());
                }
                if (authorize() && "ready".equals(runtime.discover().status())) {
                    status = "ready";
                }
            } catch (TimeoutException e) {
                status = "expired";
                failure = new BusinessException(504, "获取 Codex 设备码超时，请重新登录");
            } catch (InterruptedException e) {
                status = "canceled";
                failure = new BusinessException(409, "已取消登录");
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                // 协议异常和进程输出可能含凭据，日志与响应均不转发原文。
                log.warn("Codex login failed ({})", e.getClass().getSimpleName());
                failure = e;
            } finally {
                synchronized (CodexLoginService.this) {
                    active = null;
                    if (code.isDone()) {
                        last = new Finished(owner, code.resultNow().loginId(), new LoginStatus(status));
                    } else if (failure != null) {
                        code.completeExceptionally(failure);
                    }
                }
            }
        }

        private boolean authorize() throws IOException, InterruptedException, ExecutionException, TimeoutException {
            Path work = Files.createTempDirectory("fusion-codex-login-");
            try (var io = Executors.newVirtualThreadPerTaskExecutor()) {
                Process process = runtime.startLoginServer(work);
                try {
                    var protocol = new CodexLoginProtocol(process, json);
                    DeviceCode device = io.submit(protocol::start).get(15, TimeUnit.SECONDS);
                    code.complete(device);
                    try {
                        return io.submit(() -> protocol.awaitCompletion(device.loginId()))
                                .get(loginTimeout.toMillis(), TimeUnit.MILLISECONDS);
                    } catch (TimeoutException | InterruptedException stopped) {
                        protocol.cancel(device.loginId());
                        throw stopped;
                    }
                } finally {
                    closeServer(process);
                }
            } finally {
                Files.delete(work);
            }
        }
    }

    private void closeServer(Process process) throws InterruptedException {
        try {
            process.getOutputStream().close();
            process.waitFor(1, TimeUnit.SECONDS);
        } catch (IOException e) {
            log.warn("Unable to close Codex login input");
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly().onExit().join();
            }
        }
    }

    public record DeviceCode(String loginId, String verificationUrl, String userCode) {
        @Override
        public String toString() {
            return "Codex device authorization";
        }
    }

    public record LoginStatus(String status) {
    }

    private record Finished(long owner, String loginId, LoginStatus status) {
    }
}
