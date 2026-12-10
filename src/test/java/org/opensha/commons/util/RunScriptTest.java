package org.opensha.commons.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class RunScriptTest {

	@Rule
	public TemporaryFolder temp = new TemporaryFolder();

	@Before
	public void assumesTimeoutIsAvailable() {
		assumeTrue(Files.isExecutable(Path.of("/usr/bin/timeout")));
	}

	@Test
	public void executesTwoArgumentsWithASpacedScriptPath() throws IOException {
		Path bash = Path.of("/bin/bash");
		assumeTrue(Files.isExecutable(bash));
		Path script = temp.newFile("render map.sh").toPath();
		Files.writeString(script, "printf '%s' rendered > \"$(dirname -- \"$0\")/done.txt\"\n");

		RunScript.runScriptChecked(bash.toString(), script.toString());

		assertEquals("rendered", Files.readString(script.resolveSibling("done.txt")));
	}

	@Test
	public void reportsNonzeroExitStatus() throws IOException {
		Path bash = Path.of("/bin/bash");
		assumeTrue(Files.isExecutable(bash));
		Path script = temp.newFile("render.sh").toPath();
		Files.writeString(script, "exit 7\n");

		IOException error = assertThrows(IOException.class,
				() -> RunScript.runScriptChecked(bash.toString(), script.toString()));
		assertEquals("Script exited with status 7", error.getMessage());
	}

	@Test
	public void reportsLaunchFailure() {
		Path missingExecutable = temp.getRoot().toPath().resolve("missing-executable");
		IOException error = assertThrows(IOException.class,
				() -> RunScript.runScriptChecked(missingExecutable.toString()));
		assertEquals("Could not run the script to completion", error.getMessage());
	}

	@Test(timeout = 10000)
	public void reportsExceededTimeLimit() throws IOException {
		Path bash = Path.of("/bin/bash");
		assumeTrue(Files.isExecutable(bash));
		Path script = temp.newFile("slow render.sh").toPath();
		Files.writeString(script, "sleep 30\n");

		IOException error = assertThrows(IOException.class,
				() -> RunScript.runScriptChecked(1, bash.toString(), script.toString()));
		assertTrue(error.getMessage().contains("time limit"));
	}

	@Test(timeout = 10000)
	public void scriptUsesTheRenderTimeRemaining() throws IOException {
		assumeTrue(Files.isExecutable(Path.of("/bin/bash")));
		Path script = temp.newFile("render.sh").toPath();
		Files.writeString(script, "touch \"$(dirname -- \"$0\")/started\"\nsleep 30\n");
		ServletRenderDeadline deadline = ServletRenderDeadline.start(Duration.ofSeconds(3));

		IOException error = assertThrows(IOException.class, () -> deadline.runScript(script));
		assertTrue(error.getMessage().contains("time limit"));
		assertTrue(Files.exists(script.resolveSibling("started")));
	}

	@Test
	public void rejectsAnExpiredRenderBeforeStartingTheScript() {
		ServletRenderDeadline expired = ServletRenderDeadline.start(Duration.ZERO);
		assertThrows(IOException.class, expired::check);
		IOException error = assertThrows(IOException.class, () -> expired.runScript(Path.of("render.sh")));
		assertTrue(error.getMessage().contains("Too little time remains"));
	}
}
