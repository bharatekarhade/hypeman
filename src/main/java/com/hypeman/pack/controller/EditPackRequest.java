package com.hypeman.pack.controller;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** New details for a pack, from the admin page or its owner. The service checks the title. */
record EditPackRequest(@NotNull String title, @NotNull @Size(max = 500) String description, boolean isExplicit) {
}
