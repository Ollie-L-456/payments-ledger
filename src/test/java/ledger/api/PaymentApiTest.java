package ledger.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;

@SpringBootTest
@AutoConfigureMockMvc
class PaymentApiTest {

    @Autowired
    private MockMvc mockMvc;

    // ---------- Helpers ----------

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private String createAccount(String name) throws Exception {
        String body = mockMvc.perform(post("/accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"currency\":\"GBP\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private void deposit(String accountId, long amount) throws Exception {
        mockMvc.perform(post("/deposits")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", newKey())
                        .content("{\"accountId\":\"" + accountId + "\",\"amount\":" + amount
                                + ",\"currency\":\"GBP\",\"description\":\"Test deposit\"}"))
                .andExpect(status().isCreated());
    }

    private ResultActions transfer(String from, String to, long amount) throws Exception {
        return mockMvc.perform(post("/transfers")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", newKey())
                .content("{\"senderAccountId\":\"" + from + "\",\"receiverAccountId\":\"" + to
                        + "\",\"amount\":" + amount + ",\"currency\":\"GBP\",\"description\":\"Test transfer\"}"));
    }

    private ResultActions withdraw(String accountId, long amount) throws Exception {
        return mockMvc.perform(post("/withdrawals")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", newKey())
                .content("{\"accountId\":\"" + accountId + "\",\"amount\":" + amount
                        + ",\"currency\":\"GBP\",\"description\":\"Test withdrawal\"}"));
    }

    private void expectBalance(String accountId, long amount) throws Exception {
        mockMvc.perform(get("/accounts/" + accountId))
                .andExpect(jsonPath("$.balance.amount").value(amount));
    }

    private String idOf(ResultActions result) throws Exception {
        return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id");
    }

    // ---------- Withdrawals ----------

    @Test
    void withdrawalReducesBalance() throws Exception {
        String alice = createAccount("Alice");
        deposit(alice, 10000);

        withdraw(alice, 2500)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("WITHDRAWAL"));

        expectBalance(alice, 7500);
    }

    // The first 422: a valid request the account's current state can't allow.
    @Test
    void overdrawingReturns422() throws Exception {
        String alice = createAccount("Alice");
        deposit(alice, 1000);

        withdraw(alice, 5000)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.title").value("Payment refused"));

        expectBalance(alice, 1000);
    }

    // ---------- Transfers ----------

    @Test
    void transferMovesMoneyMinusFee() throws Exception {
        String alice = createAccount("Alice");
        String bob = createAccount("Bob");
        deposit(alice, 10000);

        transfer(alice, bob, 3000)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("TRANSFER"))
                .andExpect(jsonPath("$.entries.length()").value(3));

        expectBalance(alice, 7000);
        expectBalance(bob, 2970);
    }

    @Test
    void transferToSelfReturns400() throws Exception {
        String alice = createAccount("Alice");
        deposit(alice, 10000);

        transfer(alice, alice, 1000).andExpect(status().isBadRequest());
    }

    // ---------- Transactions and refunds ----------

    @Test
    void transactionCanBeFetchedById() throws Exception {
        String alice = createAccount("Alice");
        String bob = createAccount("Bob");
        deposit(alice, 10000);
        String transferId = idOf(transfer(alice, bob, 3000));

        mockMvc.perform(get("/transactions/" + transferId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(transferId));
    }

    @Test
    void unknownTransactionReturns404() throws Exception {
        mockMvc.perform(get("/transactions/" + UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    @Test
    void refundRestoresBalances() throws Exception {
        String alice = createAccount("Alice");
        String bob = createAccount("Bob");
        deposit(alice, 10000);
        String transferId = idOf(transfer(alice, bob, 3000));

        mockMvc.perform(post("/transactions/" + transferId + "/refund").header("Idempotency-Key", newKey()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("REVERSAL"))
                .andExpect(jsonPath("$.reversesId").value(transferId));

        expectBalance(alice, 10000);
        expectBalance(bob, 0);
    }

    @Test
    void partialRefundKeepsFee() throws Exception {
        String alice = createAccount("Alice");
        String bob = createAccount("Bob");
        deposit(alice, 10000);
        String transferId = idOf(transfer(alice, bob, 3000));

        mockMvc.perform(post("/transactions/" + transferId + "/partial-refund")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", newKey())
                        .content("{\"amount\":1000,\"currency\":\"GBP\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("PARTIAL_REFUND"));

        expectBalance(alice, 8000);
        expectBalance(bob, 1970);
    }

    // ---------- Account status ----------

    @Test
    void frozenAccountCannotSend() throws Exception {
        String alice = createAccount("Alice");
        String bob = createAccount("Bob");
        deposit(alice, 10000);

        mockMvc.perform(post("/accounts/" + alice + "/freeze"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FROZEN"));

        transfer(alice, bob, 3000).andExpect(status().isUnprocessableContent());
    }

    @Test
    void closingAccountWithMoneyReturns400() throws Exception {
        String alice = createAccount("Alice");
        deposit(alice, 10000);

        mockMvc.perform(post("/accounts/" + alice + "/close"))
                .andExpect(status().isBadRequest());
    }

    // ---------- History ----------

    @Test
    void entriesListsAccountHistory() throws Exception {
        String alice = createAccount("Alice");
        String bob = createAccount("Bob");
        deposit(alice, 10000);
        transfer(alice, bob, 3000);

        mockMvc.perform(get("/accounts/" + alice + "/entries"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void entriesCanBeFilteredByTime() throws Exception {
        String alice = createAccount("Alice");
        deposit(alice, 10000);

        mockMvc.perform(get("/accounts/" + alice + "/entries").param("from", "2099-01-01T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }
}
