package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.substrate.v1.DeliveryEvidenceV1;
import com.stonewu.fusion.substrate.v1.SignOffV1.MachineSigning;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

@Component
@RequiredArgsConstructor
public class DeliveryEvidenceExporter {
    private final PlatformTransactionManager transactions;
    private final ChargeLedgerService charges;

    // 拒绝读到调用方尚未提交的签署。v0 复核需 FOR UPDATE，不能使用 MySQL READ ONLY 事务。
    @Transactional(propagation = Propagation.NEVER)
    DeliveryEvidenceV1.Export export(long project, MachineSigning signing, Supplier<DeliveryEvidenceV1> read) {
        var tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        var evidence = tx.execute(status -> {
            charges.lockForRelease(project);
            return read.get();
        });
        // 释放派单锁和快照依赖锁后才规范化和签发。
        return evidence.export(signing);
    }
}
