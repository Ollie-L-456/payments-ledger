package ledger.api;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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
}