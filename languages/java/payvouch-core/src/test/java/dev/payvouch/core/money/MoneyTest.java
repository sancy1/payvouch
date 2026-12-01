package dev.payvouch.core.money;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;

/** T-P1.3-S1-U/I/S: money and currency (ported from dotnet MoneyTests, minus DB/JSON-converter cases). */
class MoneyTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static Path root() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.isDirectory(dir.resolve("conformance"))) {
            dir = dir.getParent();
        }
        if (dir == null) throw new IllegalStateException("repository root not found");
        return dir;
    }

    private static JsonNode vectors(String name) throws IOException {
        return MAPPER.readTree(Files.readString(root().resolve("conformance/vectors/" + name)));
    }

    @Test
    void kitMoneyVectorsValidCases() throws IOException {
        for (JsonNode v : vectors("money.json").get("valid")) {
            String amount = v.get("amountMinor").asText();
            String currency = v.get("currency").asText();
            Money money = Money.of(Long.parseLong(amount), currency);
            assertEquals(Long.parseLong(amount), money.minorUnits());
            assertEquals(currency, money.currency().code());
        }
    }

    @Test
    void kitMoneyVectorsInvalidCurrencies() {
        // Currency-level rejections from the invalid vector set (JSON-shape cases are C#-specific).
        assertThrows(IllegalArgumentException.class, () -> Money.of(10000, "ngn"));
        assertThrows(IllegalArgumentException.class, () -> Money.of(10000, "XXX"));
        assertThrows(IllegalArgumentException.class, () -> Money.of(10000, "US"));
        assertThrows(IllegalArgumentException.class, () -> Money.of(10000, "USDD"));
    }

    @Test
    void kitMoneyArithmeticVectors() throws IOException {
        for (JsonNode v : vectors("money.json").get("arithmetic")) {
            String op = v.get("op").asText();
            String expect = v.get("expect").asText();
            if (op.equals("compare")) {
                JsonNode a = v.get("a");
                JsonNode b = v.get("b");
                Money ma = Money.of(Long.parseLong(a.get("amountMinor").asText()), a.get("currency").asText());
                Money mb = Money.of(Long.parseLong(b.get("amountMinor").asText()), b.get("currency").asText());
                assertThrows(IllegalStateException.class, () -> ma.compareTo(mb));
                continue;
            }
            long aMinor = Long.parseLong(v.get("a").asText());
            long bMinor = Long.parseLong(v.get("b").asText());
            String currency = v.hasNonNull("currency") ? v.get("currency").asText() : "NGN";
            Money ma = Money.of(aMinor, currency);
            Money mb = Money.of(bMinor, currency);
            if (expect.equals("overflow error")) {
                if (op.equals("add")) assertThrows(ArithmeticException.class, () -> ma.add(mb));
                else assertThrows(ArithmeticException.class, () -> ma.multiply((int) bMinor));
            } else {
                long result = op.equals("add") ? ma.add(mb).minorUnits() : ma.multiply((int) bMinor).minorUnits();
                assertEquals(Long.parseLong(expect), result);
            }
        }
    }

    @Test
    void kitAllocationVectors() throws IOException {
        for (JsonNode v : vectors("money-allocation.json").get("vectors")) {
            Money amount = Money.of(Long.parseLong(v.get("amountMinor").asText()), "NGN");
            List<Long> weights = StreamSupport.stream(v.get("weights").spliterator(), false)
                    .map(JsonNode::asLong).collect(Collectors.toList());
            List<Long> expected = StreamSupport.stream(v.get("expected").spliterator(), false)
                    .map(n -> Long.parseLong(n.asText())).collect(Collectors.toList());
            List<Money> parts = Money.allocate(amount, weights);
            assertEquals(expected, parts.stream().map(Money::minorUnits).collect(Collectors.toList()));
            assertEquals(amount.minorUnits(), parts.stream().mapToLong(Money::minorUnits).sum());
        }
    }

    @Test
    void allocationPropertyPartsSumToWhole() {
        Random random = new Random(42);
        for (int i = 0; i < 200; i++) {
            long amount = Math.floorMod(random.nextLong(), 1_000_000L);
            int n = 1 + random.nextInt(5);
            List<Long> weights = new ArrayList<>();
            for (int j = 0; j < n; j++) weights.add((long) (1 + random.nextInt(99)));
            List<Money> parts = Money.allocate(Money.of(amount, "NGN"), weights);
            assertEquals(amount, parts.stream().mapToLong(Money::minorUnits).sum());
        }
    }

    @Test
    void noPublicMethodTakesFloatOrDouble() {
        for (var method : Money.class.getDeclaredMethods()) {
            if (!java.lang.reflect.Modifier.isPublic(method.getModifiers())) continue;
            for (var p : method.getParameterTypes()) {
                assertTrue(p != float.class && p != double.class && p != Float.class && p != Double.class,
                        "Money." + method.getName() + " must not take floating point");
            }
        }
    }

    @Test
    void smokeNairaAmountPrints() {
        Money naira = Money.of(10000, "NGN");
        assertEquals("NGN 100.00", naira.toString());
        assertEquals("100.00", naira.formatMajor());
    }
}
