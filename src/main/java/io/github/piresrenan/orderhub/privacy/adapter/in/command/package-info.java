/**
 * Offline command adapter of the erasure of a person (ADR-0033). Exposed only so the application entry point can
 * select command mode; it has no web mapping and performs nothing unless explicitly launched.
 */
@org.springframework.modulith.NamedInterface("command")
package io.github.piresrenan.orderhub.privacy.adapter.in.command;
