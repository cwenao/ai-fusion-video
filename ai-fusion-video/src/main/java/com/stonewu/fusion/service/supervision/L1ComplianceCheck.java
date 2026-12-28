package com.stonewu.fusion.service.supervision;

import java.util.List;

/** 后续词表按项目执行确定性检查，返回阻断原因码。 */
public interface L1ComplianceCheck {
    List<String> violations(long project, String dialogue);
}
