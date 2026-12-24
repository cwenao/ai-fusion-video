package com.stonewu.fusion.controller.supervision;

import com.stonewu.fusion.service.supervision.SupervisionApproval;
import com.stonewu.fusion.service.supervision.SupervisionException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class SupervisionApprovalTests {
    @Test
    void approvalDenialReturnsTheHumanDecisionContractWithoutExposingAuthorizationDetails() {
        var denied = catchThrowableOfType(SupervisionException.class, () -> SupervisionApproval.requireManager(false));
        var response = new SupervisionExceptionHandler().handleSupervisionException(denied);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody().getCode()).isEqualTo(403);
        assertThat(response.getBody().getData()).containsOnlyKeys("errorCode", "details")
                .containsEntry("errorCode", "HUMAN_APPROVAL_REQUIRED");
        assertThatCode(() -> SupervisionApproval.requireManager(true)).doesNotThrowAnyException();
    }
}
