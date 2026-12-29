package dev.alexey.devassist.analysis;

import java.io.Serial;
import java.io.Serializable;

/** Safe internal attempt telemetry; contains no incident, prompt or response data. */
public record IncidentAnalysisAttemptUsage(Integer inputTokens, Integer outputTokens, Integer totalTokens)
		implements Serializable {
	@Serial private static final long serialVersionUID = 1L;

	public static final IncidentAnalysisAttemptUsage UNKNOWN = new IncidentAnalysisAttemptUsage(null, null, null);
}
