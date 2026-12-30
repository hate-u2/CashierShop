package dev.hateu2.cashiershop;

import java.util.UUID;

/** A delivery company as the website sees it. */
public record CompanyPage(String id, String name, UUID owner) { }
