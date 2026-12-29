package dev.alexey.devassist.analysis.exception;

import dev.alexey.devassist.analysis.IncidentAnalysisAttemptUsage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class IncidentAnalysisExceptionSerializationTests {
	private static final String SUMMARY = "summary: must not be blank";
	private static final String CITATIONS = "citationIds: unknown source ID";

	@Test
	void conversionRetainsUsageWithoutParserCause() throws Exception {
		var usage = new IncidentAnalysisAttemptUsage(10, 5, 15);
		var restored = roundTrip(new IncidentAnalysisConversionException(usage));
		assertThat(restored).isExactlyInstanceOf(IncidentAnalysisConversionException.class)
				.hasMessage("Incident analysis response could not be converted.").hasNoCause();
		assertThat(((IncidentAnalysisConversionException) restored).usage()).isEqualTo(usage);
	}

	@Test
	void validationRetainsUsageAndSortedViolations() throws Exception {
		var usage = new IncidentAnalysisAttemptUsage(12, 8, 20);
		var restored = roundTrip(new IncidentAnalysisValidationException(List.of(SUMMARY, CITATIONS), usage));
		assertThat(restored).isExactlyInstanceOf(IncidentAnalysisValidationException.class)
				.hasMessage("Incident analysis validation failed.").hasNoCause();
		var validation = (IncidentAnalysisValidationException) restored;
		assertThat(validation.usage()).isEqualTo(usage);
		assertThat(validation.violations()).containsExactly(CITATIONS, SUMMARY);
	}

	@Test
	void absentTotalIsNotInferredFromKnownCounts() throws Exception {
		var usage = new IncidentAnalysisAttemptUsage(10, 5, null);
		var restored = (IncidentAnalysisConversionException) roundTrip(new IncidentAnalysisConversionException(usage));
		assertThat(restored.usage()).isEqualTo(usage);
		assertThat(restored.usage().totalTokens()).isNull();
	}

	@Test
	void defaultConstructorsPreserveUnknownUsageByValue() throws Exception {
		var conversion = (IncidentAnalysisConversionException) roundTrip(new IncidentAnalysisConversionException());
		var validation = (IncidentAnalysisValidationException) roundTrip(
				new IncidentAnalysisValidationException(List.of(SUMMARY)));
		assertThat(conversion.usage()).isEqualTo(IncidentAnalysisAttemptUsage.UNKNOWN);
		assertThat(validation.usage()).isEqualTo(IncidentAnalysisAttemptUsage.UNKNOWN);
	}

	private static IncidentAnalysisException roundTrip(IncidentAnalysisException original) throws Exception {
		var bytes = new ByteArrayOutputStream();
		try (var output = new ObjectOutputStream(bytes)) {
			output.writeObject(original);
		}
		try (var input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
			return (IncidentAnalysisException) input.readObject();
		}
	}
}
