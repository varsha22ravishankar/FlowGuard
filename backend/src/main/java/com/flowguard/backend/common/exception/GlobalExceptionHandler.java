package com.flowguard.backend.common.exception;

import com.flowguard.backend.common.response.ApiError;
import com.flowguard.backend.common.response.ApiError.FieldErrorDetail;
import com.flowguard.backend.config.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.data.mapping.PropertyReferenceException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Centralizes HTTP error translation across all FlowGuard controllers.
 * Ensures clients receive consistent, machine-readable error envelopes without
 * exposing internal stack traces.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final Clock clock;

    public GlobalExceptionHandler(Clock clock) {
        this.clock = clock;
    }

    @ExceptionHandler(FlowGuardException.class)
    public ResponseEntity<ApiError> handleFlowGuardException(
            FlowGuardException ex, HttpServletRequest request) {
        log.warn("Domain error [{}]: {} (path={})", ex.getErrorCode(), ex.getMessage(), request.getRequestURI());
        return buildError(ex.getStatus(), ex.getErrorCode(), ex.getMessage(), request, null);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidationException(
            MethodArgumentNotValidException ex, HttpServletRequest request) {
        List<FieldErrorDetail> fieldErrors = ex.getBindingResult().getFieldErrors().stream()
                .map(err -> new FieldErrorDetail(err.getField(), err.getDefaultMessage()))
                .toList();
        log.warn("Validation failed with {} field error(s) on path={}", fieldErrors.size(), request.getRequestURI());
        return buildError(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Request validation failed", request, fieldErrors);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiError> handleConstraintViolation(
            ConstraintViolationException ex, HttpServletRequest request) {
        List<FieldErrorDetail> fieldErrors = ex.getConstraintViolations().stream()
                .map(v -> new FieldErrorDetail(v.getPropertyPath().toString(), v.getMessage()))
                .toList();
        log.warn("Constraint violation with {} error(s) on path={}", fieldErrors.size(), request.getRequestURI());
        return buildError(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Request constraint validation failed", request, fieldErrors);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> handleUnreadableBody(
            HttpMessageNotReadableException ex, HttpServletRequest request) {
        log.warn("Malformed request body on path={}: {}", request.getRequestURI(), ex.getMostSpecificCause().getMessage());
        return buildError(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Malformed JSON request payload or invalid field format", request, null);
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ApiError> handleMissingHeader(
            MissingRequestHeaderException ex, HttpServletRequest request) {
        String message = "Required header '" + ex.getHeaderName() + "' is missing";
        log.warn("{} (path={})", message, request.getRequestURI());
        return buildError(HttpStatus.BAD_REQUEST, "MISSING_HEADER", message, request, null);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiError> handleTypeMismatch(
            MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
        String message = "Invalid value '" + ex.getValue() + "' for parameter '" + ex.getName() + "'";
        log.warn("{} (path={})", message, request.getRequestURI());
        return buildError(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", message, request, null);
    }

    @ExceptionHandler(PropertyReferenceException.class)
    public ResponseEntity<ApiError> handleInvalidSortProperty(
            PropertyReferenceException ex, HttpServletRequest request) {
        String message = "Invalid sort field '" + ex.getPropertyName() + "'";
        log.warn("{} (path={})", message, request.getRequestURI());
        return buildError(HttpStatus.BAD_REQUEST, "INVALID_SORT_FIELD", message, request, null);
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<ApiError> handleOptimisticLockConflict(
            ObjectOptimisticLockingFailureException ex, HttpServletRequest request) {
        log.warn("Optimistic lock conflict on path={}: {}", request.getRequestURI(), ex.getMessage());
        return buildError(
                HttpStatus.CONFLICT,
                "CONCURRENT_MODIFICATION",
                "The resource was modified concurrently; please reload and retry",
                request,
                null);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiError> handleNoResourceFound(
            NoResourceFoundException ex, HttpServletRequest request) {
        return buildError(HttpStatus.NOT_FOUND, "ENDPOINT_NOT_FOUND", "Endpoint not found: " + request.getRequestURI(), request, null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpectedException(
            Exception ex, HttpServletRequest request) {
        log.error("Unhandled exception on path={}", request.getRequestURI(), ex);
        return buildError(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "An unexpected internal error occurred", request, null);
    }

    private ResponseEntity<ApiError> buildError(
            HttpStatus status,
            String errorCode,
            String message,
            HttpServletRequest request,
            List<FieldErrorDetail> fieldErrors) {
        String correlationId = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        Instant now = Instant.now(clock);
        ApiError body = (fieldErrors == null || fieldErrors.isEmpty())
                ? ApiError.of(errorCode, message, status.value(), request.getRequestURI(), now, correlationId)
                : ApiError.withFieldErrors(errorCode, message, status.value(), request.getRequestURI(), now, correlationId, fieldErrors);
        return ResponseEntity.status(status).body(body);
    }
}
