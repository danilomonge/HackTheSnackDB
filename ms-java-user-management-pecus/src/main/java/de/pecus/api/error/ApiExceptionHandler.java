package de.pecus.api.error;

import java.sql.SQLException;
import java.util.Collections;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import de.pecus.api.exception.InvalidRequestException;
import de.pecus.api.util.ResponseUtil;
import de.pecus.api.vo.ResponseErrorVO;
import de.pecus.api.vo.ResponseVO;

/** Client mistakes that only surface as exceptions, answered in the usual response shape. */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(InvalidRequestException.class)
    public ResponseEntity<ResponseVO<Object>> invalidRequest(InvalidRequestException e) {
        return badRequest("INVALID_PARAMETERS_ERROR", e.getMessage());
    }

    /** Two requests can both pass the duplicate check; the unique index then stops the second. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ResponseVO<Object>> constraintViolation(DataIntegrityViolationException e) {
        String state = sqlState(e);
        if ("23505".equals(state)) {
            return badRequest("DUPLICATED_ERROR", "This entry already exists");
        }
        if ("23503".equals(state)) {
            return badRequest("NOT_FOUND_ERROR", "A referenced id does not exist");
        }
        log.error("Data integrity violation", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(ResponseUtil.getErrorResponse(e));
    }

    private static String sqlState(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException) {
                return ((SQLException) cause).getSQLState();
            }
        }
        return null;
    }

    private static ResponseEntity<ResponseVO<Object>> badRequest(String key, String message) {
        ResponseVO<Object> response = new ResponseVO<>();
        response.setSuccess(false);
        response.setErrors(Collections.singletonList(new ResponseErrorVO("400", key, message, null)));
        return ResponseEntity.badRequest().body(response);
    }
}
