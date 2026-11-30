package com.beca.transactions.application.usecase;

import com.beca.transactions.domain.exception.InvalidTransactionException;
import com.beca.transactions.domain.model.ExchangeCurrency;
import com.beca.transactions.domain.model.Transaction;
import com.beca.transactions.domain.port.TransactionRepositoryPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

@Service
public class TransactionReportService {

    private static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
    private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final String CSV_HEADER = "data;tipo;categoria;descricao;valor_brl;status;motivo_rejeicao;valor_usd;valor_eur";
    private static final String UTF8_BOM = "\uFEFF";
    private static final String CSV_LINE_ENDING = "\r\n";

    private final TransactionRepositoryPort transactions;
    private final Clock clock;

    @Autowired
    public TransactionReportService(TransactionRepositoryPort transactions) {
        this(transactions, Clock.system(ZONE));
    }

    public TransactionReportService(TransactionRepositoryPort transactions, Clock clock) {
        this.transactions = transactions;
        this.clock = clock.withZone(ZONE);
    }

    public byte[] generateCsvReport(Long userId, LocalDate dataInicio, LocalDate dataFim) {
        LocalDate startDate = dataInicio;
        LocalDate endDate = dataFim;

        if (startDate == null && endDate == null) {
            YearMonth currentMonth = YearMonth.now(clock);
            startDate = currentMonth.atDay(1);
            endDate = currentMonth.atEndOfMonth();
        }

        if (startDate == null || endDate == null) {
            String missingField = startDate == null ? "dataInicio" : "dataFim";
            throw new InvalidTransactionException(
                    "Para filtrar por período, informe a data inicial e a data final.",
                    Map.of(missingField, "Informe este campo junto com a outra data.")
            );
        }

        if (startDate.isAfter(endDate)) {
            throw new InvalidTransactionException(
                    "A data inicial deve ser anterior ou igual à data final.",
                    Map.of("dataInicio", "Deve ser anterior ou igual a dataFim.",
                            "dataFim", "Deve ser posterior ou igual a dataInicio.")
            );
        }

        if (startDate.plusYears(1).isBefore(endDate)) {
            throw new InvalidTransactionException(
                    "O período do relatório não pode ser superior a 1 ano.",
                    Map.of("dataInicio", "Deve ficar a no máximo um ano de dataFim.",
                            "dataFim", "Deve ficar a no máximo um ano de dataInicio.")
            );
        }

        Instant startInclusive = startDate.atStartOfDay(ZONE).toInstant();
        Instant endExclusive = endDate.plusDays(1).atStartOfDay(ZONE).toInstant();
        List<Transaction> visibleTransactions =
                transactions.findVisibleByUserIdBetween(userId, startInclusive, endExclusive);

        StringBuilder sb = new StringBuilder();
        sb.append(UTF8_BOM).append(CSV_HEADER).append(CSV_LINE_ENDING);

        for (Transaction transaction : visibleTransactions) {
            sb.append(toCsvRow(transaction)).append(CSV_LINE_ENDING);
        }

        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private String toCsvRow(Transaction transaction) {
        String data = transaction.getCreationDate() != null
                ? DATE_TIME_FORMATTER.format(transaction.getCreationDate().atZone(ZONE))
                : "";
        String tipo = transaction.getType() != null
                ? transaction.getType().name()
                : "";
        String categoria = transaction.getCategory() != null
                ? transaction.getCategory()
                : "";
        String descricao = transaction.getDescription() != null
                ? transaction.getDescription()
                : "";
        String valorBrl = formatAmount(transaction.getAmount());
        String status = transaction.getStatus() != null
                ? transaction.getStatus().name()
                : "";
        String motivoRejeicao = transaction.getRejectionReason() != null
                ? transaction.getRejectionReason()
                : "";
        String valorUsd = extractConvertedAmount(transaction, ExchangeCurrency.USD);
        String valorEur = extractConvertedAmount(transaction, ExchangeCurrency.EUR);

        return String.join(";",
                escapeCsv(data),
                escapeCsv(tipo),
                escapeCsv(categoria),
                escapeCsv(descricao),
                escapeCsv(valorBrl),
                escapeCsv(status),
                escapeCsv(motivoRejeicao),
                escapeCsv(valorUsd),
                escapeCsv(valorEur)
        );
    }

    private String extractConvertedAmount(Transaction transaction, ExchangeCurrency currency) {
        if (transaction.getExchangeRates() == null || transaction.getAmount() == null) {
            return "";
        }
        return transaction.getExchangeRates().stream()
                .filter(rate -> rate.currency() == currency)
                .findFirst()
                .map(rate -> rate.convertFromBrl(transaction.getAmount()))
                .map(TransactionReportService::formatAmount)
                .orElse("");
    }

    private static String formatAmount(BigDecimal amount) {
        return amount.toPlainString().replace('.', ',');
    }

    private String escapeCsv(String value) {
        if (value == null) {
            return "";
        }
        String sanitized = value;
        String trimmed = sanitized.stripLeading();
        if (trimmed.startsWith("=") || trimmed.startsWith("+") || trimmed.startsWith("-") || trimmed.startsWith("@")) {
            sanitized = "'" + sanitized;
        }
        if (sanitized.contains(";") || sanitized.contains("\"") || sanitized.contains("\n") || sanitized.contains("\r")) {
            return "\"" + sanitized.replace("\"", "\"\"") + "\"";
        }
        return sanitized;
    }
}
