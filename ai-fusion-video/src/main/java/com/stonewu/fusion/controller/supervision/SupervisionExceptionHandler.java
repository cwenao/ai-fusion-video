package com.stonewu.fusion.controller.supervision;

import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.service.supervision.SupervisionException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SupervisionExceptionHandler {

    @ExceptionHandler(SupervisionException.class)
    public ResponseEntity<CommonResult<Map<String, Object>>> handleSupervisionException(SupervisionException ex) {
        HttpStatus status = HttpStatus.resolve(ex.getCode());
        if (status == null || status.is2xxSuccessful() || status.is3xxRedirection()) {
            status = HttpStatus.CONFLICT;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("errorCode", ex.getErrorCode());
        payload.put("details", ex.getDetails());
        CommonResult<Map<String, Object>> body = new CommonResult<>();
        body.setCode(ex.getCode());
        body.setMsg(ex.getMessage());
        body.setData(payload);
        return ResponseEntity.status(status).body(body);
    }
}
