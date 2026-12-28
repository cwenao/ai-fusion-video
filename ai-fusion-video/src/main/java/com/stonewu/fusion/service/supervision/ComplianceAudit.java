package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.entity.supervision.ComplianceAuditLog;
import com.stonewu.fusion.mapper.supervision.ComplianceAuditLogMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Component
@RequiredArgsConstructor
public class ComplianceAudit {
    private final ComplianceAuditLogMapper logs;

    // 独立提交。业务写入因红灯回滚时仍保留原句和命中记录。
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void append(List<ComplianceAuditLog> entries) {
        entries.forEach(logs::insert);
    }
}
