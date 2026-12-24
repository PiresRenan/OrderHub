package io.github.piresrenan.orderhub.architecture.fixture.beta.adapter;

/** Test-only adapter that wrongly sees the adapter of another module. */
public class BetaAdapter {
    private final io.github.piresrenan.orderhub.architecture.fixture.alpha.adapter.AlphaAdapter other = null;
}
