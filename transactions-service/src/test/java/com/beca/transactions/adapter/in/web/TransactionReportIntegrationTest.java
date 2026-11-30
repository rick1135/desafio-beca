package com.beca.transactions.adapter.in.web;

import com.beca.transactions.domain.model.AuthenticatedUser;
import com.beca.transactions.domain.model.Transaction;
import com.beca.transactions.domain.model.TransactionStatus;
import com.beca.transactions.domain.model.TransactionType;
import com.beca.transactions.domain.port.TransactionRepositoryPort;
import com.beca.transactions.domain.port.UserAuthenticationPort;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:tc:postgresql:16:///transaction_report_test")
@ActiveProfiles("test")
class TransactionReportIntegrationTest {
    private static final long ANA = 101L;
    private static final long BETO = 202L;

    @LocalServerPort
    private int port;

    @Autowired
    private TransactionRepositoryPort transactions;

    @MockitoBean
    private UserAuthenticationPort auth;

    @Test
    void downloadsOnlyVisibleTransactionsWithinTheLocalDateRange() throws Exception {
        given(auth.authenticate("ana@example.com", "senha-teste"))
                .willReturn(Optional.of(new AuthenticatedUser(ANA, "Ana", "ana@example.com")));
        given(auth.authenticate("beto@example.com", "senha-teste"))
                .willReturn(Optional.of(new AuthenticatedUser(BETO, "Beto", "beto@example.com")));

        save(TransactionType.PURCHASE, ANA, null, "Alimentação", "Compra recusada",
                "2026-11-10T03:00:00Z", TransactionStatus.REJECTED, "Saldo insuficiente para a transação");
        save(TransactionType.PURCHASE, BETO, null, "Lazer", "Compra privada",
                "2026-11-10T14:00:00Z", TransactionStatus.APPROVED, null);
        save(TransactionType.TRANSFER, BETO, ANA, null, "Transferência recebida",
                "2026-11-11T02:59:59Z", TransactionStatus.APPROVED, null);
        save(TransactionType.TRANSFER, BETO, ANA, null, "Transferência recusada",
                "2026-11-10T18:00:00Z", TransactionStatus.REJECTED, "Limite excedido");
        save(TransactionType.PURCHASE, ANA, null, "Lazer", "Antes do período",
                "2026-11-10T02:59:59Z", TransactionStatus.APPROVED, null);
        save(TransactionType.TRANSFER, BETO, ANA, null, "Depois do período",
                "2026-11-11T03:00:00Z", TransactionStatus.APPROVED, null);

        try (HttpClient client = HttpClient.newHttpClient()) {
            var anaReport = download(client, "ana@example.com");
            assertThat(anaReport.statusCode()).isEqualTo(200);
            assertThat(anaReport.headers().firstValue("Content-Disposition"))
                    .contains("attachment; filename=\"transacoes.csv\"");
            assertThat(anaReport.headers().firstValue("Content-Type").orElseThrow())
                    .containsIgnoringCase("text/csv").containsIgnoringCase("UTF-8");
            assertThat(anaReport.body()).startsWith((byte) 0xEF, (byte) 0xBB, (byte) 0xBF);
            assertThat(new String(anaReport.body(), StandardCharsets.UTF_8).lines().toList())
                    .containsExactly(
                            "\uFEFFdata;tipo;categoria;descricao;valor_brl;status;motivo_rejeicao;valor_usd;valor_eur",
                            "2026-11-10 23:59:59;TRANSFER;;Transferência recebida;150,50;APPROVED;;;",
                            "2026-11-10 00:00:00;PURCHASE;Alimentação;Compra recusada;150,50;REJECTED;Saldo insuficiente para a transação;;"
                    );

            var betoReport = download(client, "beto@example.com");
            assertThat(betoReport.statusCode()).isEqualTo(200);
            assertThat(new String(betoReport.body(), StandardCharsets.UTF_8))
                    .contains("Compra privada", "Transferência recebida", "Transferência recusada")
                    .doesNotContain("Compra recusada", "Depois do período");
        }
    }

    private HttpResponse<byte[]> download(HttpClient client, String email) throws Exception {
        String token = Base64.getEncoder().encodeToString(
                (email + ":senha-teste").getBytes(StandardCharsets.UTF_8));
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                        + "/reports/transactions/csv?dataInicio=2026-11-10&dataFim=2026-11-10"))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Basic " + token)
                .header("Accept", "text/csv")
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private void save(TransactionType type, long origin, Long destination, String category, String description,
                      String createdAt, TransactionStatus status, String rejectionReason) {
        transactions.save(new Transaction(null, type, new BigDecimal("150.50"), category, origin,
                destination, status, rejectionReason, null, description, Instant.parse(createdAt),
                List.of(), null));
    }
}
