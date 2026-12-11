package org.opensha.commons.util;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/** A deadline checked by a servlet between stages of a render. */
public final class ServletRenderDeadline {

	private final long endNanos;

	private ServletRenderDeadline(Duration limit) {
		endNanos = System.nanoTime() + limit.toNanos();
	}

	public static ServletRenderDeadline start() {
		return start(Duration.ofSeconds(ServletWorkLimits.RENDER_SECONDS));
	}

	static ServletRenderDeadline start(Duration limit) {
		return new ServletRenderDeadline(limit);
	}

	public void check() throws IOException {
		if (remainingNanos() <= 0)
			throw new IOException("Render exceeded its overall time limit.");
	}

	/** Passes the remaining budget to the checked script runner, at its whole-second granularity. */
	public void runScript(Path script) throws IOException {
		long seconds = TimeUnit.NANOSECONDS.toSeconds(remainingNanos());
		// GNU timeout treats a duration of zero as unlimited.
		if (seconds <= 0)
			throw new IOException("Too little time remains to start the GMT script within the render time limit.");
		RunScript.runScriptChecked((int) Math.min(seconds, ServletWorkLimits.SCRIPT_SECONDS),
				"/bin/bash", script.toAbsolutePath().toString());
	}

	private long remainingNanos() {
		return endNanos - System.nanoTime();
	}
}
