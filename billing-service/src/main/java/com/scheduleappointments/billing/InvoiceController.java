package com.scheduleappointments.billing;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@RestController
@RequestMapping("/invoices")
public class InvoiceController {

    private final InvoiceRepository invoices;

    public InvoiceController(InvoiceRepository invoices) {
        this.invoices = invoices;
    }

    // Someone else's invoice is a 404, not a 403: it doesn't reveal that the id exists
    @GetMapping("/{id}")
    public Invoice get(@AuthenticationPrincipal Jwt caller, @PathVariable UUID id) {
        return invoices.findById(id)
                .filter(invoice -> invoice.getClientId().equals(callerId(caller)))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    /** The logged-in client's invoices, newest first. */
    @GetMapping
    public PagedModel<Invoice> mine(@AuthenticationPrincipal Jwt caller,
                                    @RequestParam(defaultValue = "0") @Min(0) int page,
                                    @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return new PagedModel<>(invoices.findByClientIdOrderByCreatedAtDescIdDesc(callerId(caller), PageRequest.of(page, size)));
    }

    private static UUID callerId(Jwt caller) {
        return UUID.fromString(caller.getSubject());
    }
}
