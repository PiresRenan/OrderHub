/**
 * The transport profile of the retained deployment (ADR-0029). The server checks it on its own; a command that runs
 * without a web server calls {@link io.github.piresrenan.orderhub.security.transport.TlsProfileGuard}.
 */
@org.springframework.modulith.NamedInterface("transport")
package io.github.piresrenan.orderhub.security.transport;
