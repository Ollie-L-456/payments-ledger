package ledger.api;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import ledger.AccountType;

import ledger.Account;
import ledger.ILedger;

@RestController
@RequestMapping("/accounts")
public class AccountController {

    private final ILedger ledger;

    public AccountController(ILedger ledger) {
        this.ledger = ledger;
    }

    @GetMapping("/{id}")
    public AccountResponse getAccount(@PathVariable UUID id) {
        Account account = ledger.getAccount(id);
        return AccountResponse.from(account, ledger.getBalance(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AccountResponse createAccount(@RequestBody CreateAccountRequest request) {
        Account account = ledger.createAccount(request.name(), AccountType.LIABILITY, request.currency());
        return AccountResponse.from(account, ledger.getBalance(account.id()));
    }
}