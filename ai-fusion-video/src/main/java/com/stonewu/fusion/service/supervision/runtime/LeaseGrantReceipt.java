package com.stonewu.fusion.service.supervision.runtime;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

public record LeaseGrantReceipt(@JsonUnwrapped LeasePublicSummary lease, String leaseToken) {
}
