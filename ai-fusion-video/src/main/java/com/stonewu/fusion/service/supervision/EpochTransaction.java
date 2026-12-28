package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

/** 停机决策是应提交的业务结果。只有事务成功结束后才通知外层调用者。 */
final class EpochTransaction {
    private EpochTransaction() {
    }

    private record Result<T>(T value, RunEpochService.Held held) {
    }

    static <T> T commit(TransactionTemplate tx, Supplier<T> operation) {
        Result<T> result = tx.execute(status -> {
            try {
                return new Result<>(operation.get(), null);
            } catch (RunEpochService.Held held) {
                return new Result<>(null, held);
            }
        });
        if (result.held() != null) {
            throw result.held();
        }
        return result.value();
    }
}
