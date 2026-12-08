package com.scheduleappointments.billing;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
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
    public List<Invoice> mine(@AuthenticationPrincipal Jwt caller) {
        return invoices.findByClientIdOrderByCreatedAtDesc(callerId(caller));
    }

    private static UUID callerId(Jwt caller) {
        return UUID.fromString(caller.getSubject());
    }
}
