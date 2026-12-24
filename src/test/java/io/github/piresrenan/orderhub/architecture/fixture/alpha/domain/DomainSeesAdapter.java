package io.github.piresrenan.orderhub.architecture.fixture.alpha.domain;

/** Test-only domain class that wrongly sees an adapter of its own module. */
public class DomainSeesAdapter {
    private final io.github.piresrenan.orderhub.architecture.fixture.alpha.adapter.AlphaAdapter adapter = null;
}
