package ledger.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import ledger.exceptions.AccountNotActiveException;
import ledger.exceptions.AccountNotFoundException;
import ledger.exceptions.CurrencyMismatchException;
import ledger.exceptions.IdempotencyConflictException;
import ledger.exceptions.InsufficientFundsException;
import ledger.exceptions.LedgerException;
import ledger.exceptions.TransactionNotFoundException;
import ledger.exceptions.UnbalancedTransactionException;
import ledger.exceptions.ValidationException;

@RestControllerAdvice
public class ApiExceptionHandler {

    // 400: the request is wrong
    @ExceptionHandler({ValidationException.class, CurrencyMismatchException.class, UnbalancedTransactionException.class})
    public ProblemDetail badRequest(LedgerException e) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid request", e);
    }

    // 404: The request does not exist
    @ExceptionHandler({AccountNotFoundException.class, TransactionNotFoundException.class, })
     public ProblemDetail notFound(LedgerException e) {
        return problem(HttpStatus.NOT_FOUND, "Not found", e);
    }

    // 409: The idempotency key was already used for a different request
    @ExceptionHandler({IdempotencyConflictException.class})
    public ProblemDetail conflict(IdempotencyConflictException e) {
        return problem(HttpStatus.CONFLICT, "idempotency key conflict", e);
    }

    // 422: a valid request that the accounts' current  current state won't allow
    @ExceptionHandler({InsufficientFundsException.class, AccountNotActiveException.class})
    public ProblemDetail unprocessable(LedgerException e) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT,  "Payment refused", e);
    }

    // Any other ledger exception
    @ExceptionHandler({LedgerException.class}) 
    public ProblemDetail otherLedgerError(LedgerException e) {
        return problem(HttpStatus.BAD_REQUEST, "Request rejected", e);
    }

    private static ProblemDetail problem(HttpStatus status, String title, Exception e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, e.getMessage());
        problem.setTitle(title);
        return problem;
    }
}