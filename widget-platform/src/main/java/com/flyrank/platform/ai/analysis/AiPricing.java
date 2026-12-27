package com.flyrank.platform.ai.analysis;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;

import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingRegistry;
import com.knuddels.jtokkit.api.EncodingType;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AiPricing {

    public static final int MAX_OUTPUT_TOKENS = 300;
    private static final int CHAT_FORMAT_OVERHEAD_TOKENS = 64;
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);
    private static final String CL100K = "cl100k_base";
    private static final String O200K = "o200k_base";

    private final BigDecimal inputUsdPerMillion;
    private final BigDecimal outputUsdPerMillion;
    private final String configuredEncoding;
    private final EncodingRegistry encodingRegistry;

    public AiPricing(
            @Value("${app.ai.pricing.input-usd-per-million:0}") BigDecimal inputUsdPerMillion,
            @Value("${app.ai.pricing.output-usd-per-million:0}") BigDecimal outputUsdPerMillion,
            @Value("${openai.encoding:}") String configuredEncoding) {
        validatePrice(inputUsdPerMillion, "input");
        validatePrice(outputUsdPerMillion, "output");
        String normalizedEncoding = configuredEncoding == null ? "" : configuredEncoding.strip().toLowerCase(Locale.ROOT);
        if (!normalizedEncoding.isEmpty() && !normalizedEncoding.equals(CL100K) && !normalizedEncoding.equals(O200K)) {
            throw new IllegalArgumentException("AI tokenizer encoding must be cl100k_base or o200k_base");
        }
        this.inputUsdPerMillion = inputUsdPerMillion;
        this.outputUsdPerMillion = outputUsdPerMillion;
        this.configuredEncoding = normalizedEncoding;
        this.encodingRegistry = Encodings.newDefaultEncodingRegistry();
    }

    public PricingSnapshot snapshotForModel(String model) {
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("AI model must be configured");
        }
        String normalizedModel = model.strip();
        String encodingName = configuredEncoding.isEmpty()
                ? encodingForModel(normalizedModel)
                : configuredEncoding;
        Encoding encoding = encodingRegistry.getEncoding(
                encodingName.equals(O200K) ? EncodingType.O200K_BASE : EncodingType.CL100K_BASE);
        String version = pricingVersion(normalizedModel, encodingName, inputUsdPerMillion, outputUsdPerMillion);
        return new PricingSnapshot(
                normalizedModel,
                encodingName,
                encoding,
                inputUsdPerMillion,
                outputUsdPerMillion,
                version);
    }

    public boolean isConfigured() {
        return inputUsdPerMillion.signum() > 0 || outputUsdPerMillion.signum() > 0;
    }

    private String encodingForModel(String model) {
        String normalized = model.toLowerCase(Locale.ROOT);
        if (normalized.startsWith("gpt-4o")
                || normalized.startsWith("gpt-4.1")
                || normalized.startsWith("o1")
                || normalized.startsWith("o3")
                || normalized.startsWith("o4")) {
            return O200K;
        }
        if (normalized.startsWith("gpt-4")
                || normalized.startsWith("gpt-3.5")
                || normalized.startsWith("text-")) {
            return CL100K;
        }
        throw new IllegalArgumentException(
                "No tokenizer mapping exists for model " + model + "; configure OPENAI_ENCODING explicitly");
    }

    private void validatePrice(BigDecimal price, String kind) {
        if (price == null || price.signum() < 0 || price.precision() > 12 || price.scale() > 9) {
            throw new IllegalArgumentException("AI " + kind + " token price must be non-negative with at most 12 digits and 9 decimals");
        }
    }

    private String pricingVersion(
            String model,
            String encoding,
            BigDecimal inputPrice,
            BigDecimal outputPrice) {
        String configuration = model + "|" + encoding + "|" + inputPrice.toPlainString() + "|" + outputPrice.toPlainString();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(configuration.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    public static final class PricingSnapshot {

        private final String model;
        private final String tokenizer;
        private final Encoding encoding;
        private final BigDecimal inputUsdPerMillion;
        private final BigDecimal outputUsdPerMillion;
        private final String version;

        private PricingSnapshot(
                String model,
                String tokenizer,
                Encoding encoding,
                BigDecimal inputUsdPerMillion,
                BigDecimal outputUsdPerMillion,
                String version) {
            this.model = model;
            this.tokenizer = tokenizer;
            this.encoding = encoding;
            this.inputUsdPerMillion = inputUsdPerMillion;
            this.outputUsdPerMillion = outputUsdPerMillion;
            this.version = version;
        }

        public String model() {
            return model;
        }

        public String tokenizer() {
            return tokenizer;
        }

        public BigDecimal inputUsdPerMillion() {
            return inputUsdPerMillion;
        }

        public BigDecimal outputUsdPerMillion() {
            return outputUsdPerMillion;
        }

        public String version() {
            return version;
        }

        public int conservativeInputTokenReservation(String prompt) {
            Objects.requireNonNull(prompt, "prompt");
            return Math.addExact(encoding.encode(prompt).size(), CHAT_FORMAT_OVERHEAD_TOKENS);
        }

        public BigDecimal estimate(int inputTokens, int outputTokens) {
            if (inputTokens < 0 || outputTokens < 0) {
                throw new IllegalArgumentException("Token usage must not be negative");
            }
            if (inputUsdPerMillion.signum() == 0 && outputUsdPerMillion.signum() == 0) {
                throw new IllegalStateException("AI token pricing must be configured before processing leads");
            }
            return inputUsdPerMillion.multiply(BigDecimal.valueOf(inputTokens))
                    .add(outputUsdPerMillion.multiply(BigDecimal.valueOf(outputTokens)))
                    .divide(MILLION, 9, RoundingMode.CEILING);
        }
    }
}
