package dev.alexey.devassist.analysis.exception;

import dev.alexey.devassist.analysis.IncidentAnalysisAttemptUsage;

public sealed interface RepairableAnalysisFailure
		permits IncidentAnalysisConversionException, IncidentAnalysisValidationException {
	IncidentAnalysisAttemptUsage usage();
}
