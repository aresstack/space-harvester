package com.aresstack.spaceharvester.provingground.run;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

/**
 * How a project is run.
 *
 * @param actionTimeout   how long one action or assertion may wait for its element; zero = Playwright's default
 * @param outputDirectory where traces ({@code <suite>/<case>/<user>.zip}) and failure screenshots go; null = none
 * @param only            the test cases to run as {@code <suite>/<case>}; empty = all
 * @param clock           the clock for one-time codes and dates
 * @param junit           run each test case as its exported JUnit test, started this way (null = play the steps)
 * @param junitStarted    gets each exported test's Playwright when it starts, to close it when the run is stopped
 * @param login           how the steps log in at the project's website when it asks (null = never)
 */
public record RunOptions(Duration actionTimeout, Path outputDirectory, List<String> only, Clock clock,
                         com.aresstack.spaceharvester.provingground.player.JUnitExport.Launch junit,
                         java.util.function.Consumer<AutoCloseable> junitStarted,
                         com.aresstack.spaceharvester.provingground.site.SiteLogin login) {

    public RunOptions {
        actionTimeout = actionTimeout == null ? Duration.ZERO : actionTimeout;
        only = only == null ? List.of() : List.copyOf(only);
        clock = clock == null ? Clock.systemDefaultZone() : clock;
    }

    public RunOptions(Duration actionTimeout, Path outputDirectory, List<String> only, Clock clock,
                      com.aresstack.spaceharvester.provingground.player.JUnitExport.Launch junit,
                      java.util.function.Consumer<AutoCloseable> junitStarted) {
        this(actionTimeout, outputDirectory, only, clock, junit, junitStarted, null);
    }

    public static RunOptions defaults() {
        return new RunOptions(Duration.ZERO, null, List.of(), null, null, null);
    }

    public RunOptions withActionTimeout(Duration value) {
        return new RunOptions(value, outputDirectory, only, clock, junit, junitStarted, login);
    }

    public RunOptions withOutputDirectory(Path value) {
        return new RunOptions(actionTimeout, value, only, clock, junit, junitStarted, login);
    }

    public RunOptions withOnly(List<String> value) {
        return new RunOptions(actionTimeout, outputDirectory, value, clock, junit, junitStarted, login);
    }

    public RunOptions withClock(Clock value) {
        return new RunOptions(actionTimeout, outputDirectory, only, value, junit, junitStarted, login);
    }

    public RunOptions withLogin(com.aresstack.spaceharvester.provingground.site.SiteLogin value) {
        return new RunOptions(actionTimeout, outputDirectory, only, clock, junit, junitStarted, value);
    }

    public RunOptions withJunit(com.aresstack.spaceharvester.provingground.player.JUnitExport.Launch value) {
        return new RunOptions(actionTimeout, outputDirectory, only, clock, value, junitStarted, login);
    }

    public RunOptions withJunit(com.aresstack.spaceharvester.provingground.player.JUnitExport.Launch value,
                                java.util.function.Consumer<AutoCloseable> started) {
        return new RunOptions(actionTimeout, outputDirectory, only, clock, value, started, login);
    }
}
