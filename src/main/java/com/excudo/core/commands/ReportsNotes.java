package com.excudo.core.commands;

import java.util.List;

/**
 * A command with something to tell the agent after it succeeds, such as a new
 * shape covering another. The console prints these as they arise; over MCP the
 * display goes nowhere the agent can read, so execute_commands returns them.
 */
public interface ReportsNotes {

    /** Lines starting "NOTE:", in the order they arose; empty before it has run. */
    List<String> getNotes();
}
