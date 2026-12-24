package io.github.piresrenan.orderhub.architecture.fixture.alpha.application;

/** Test-only application class that wrongly sees an adapter of its own module. */
public class ApplicationSeesAdapter {
    private final io.github.piresrenan.orderhub.architecture.fixture.alpha.adapter.AlphaAdapter adapter = null;
}
