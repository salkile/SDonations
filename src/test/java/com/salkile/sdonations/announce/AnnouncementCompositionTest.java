package com.salkile.sdonations.announce;

import com.salkile.sdonations.api.model.Product;
import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.api.model.TransactionKind;
import com.salkile.sdonations.api.model.TransactionStatus;
import com.salkile.sdonations.config.AnnouncementSettings;
import com.salkile.sdonations.util.Placeholders;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies how a template becomes chat lines: header above the block, face on the anchor line, the
 * celebration line below — and that the {@code [Store]} style prefix is a template concern, not something
 * the code injects.
 */
class AnnouncementCompositionTest {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private static Transaction transaction() {
        return new Transaction(1L, "manual", "sim-1", TransactionKind.PURCHASE, TransactionStatus.COMPLETED,
                "Salkile", "069a79f4-44e9-4726-a5be-fca90e38aaf5", new BigDecimal("49.90"), "BRL",
                List.of(new Product("vip_supremo", "VIP Supremo", 1, null)),
                Instant.parse("2026-12-08T12:00:00Z"), Instant.parse("2026-12-08T12:00:00Z"), null, null);
    }

    private static AnnouncementSettings settings(String chat) {
        return new AnnouncementSettings(true, chat, "", "", 10, 60, 10, "", "", 0.7f, 1.2f, "", "", true,
                new AnnouncementSettings.Filters(true, List.of(), List.of(), List.of(), List.of(), List.of(),
                        List.of()), Map.of(), "left", 2, false, false);
    }

    private static List<Component> face() {
        List<Component> rows = new ArrayList<>(8);
        for (int i = 0; i < 8; i++) {
            rows.add(MM.deserialize("<green>████████</green>"));
        }
        return rows;
    }

    private static List<String> compose(String template, AnnouncementSettings settings) {
        // composeChat is package-private and free of Bukkit, which is exactly why it can be tested.
        AnnouncementService service = new AnnouncementService(null, null, null);
        return service.composeChat(settings, template,
                        Placeholders.forTransaction(transaction(), "Survival"),
                        face()).stream()
                .map(component -> PlainTextComponentSerializer.plainText().serialize(component))
                .toList();
    }

    @Test
    void headerStaysAboveTheFaceAndTheMessageSitsBesideIt() {
        List<String> lines = compose("""
                ✦ NOVA COMPRA ✦
                {head}  {player} adquiriu {product}
                        por {amount} {currency}!
                        Solte GG para comemorar!""", settings(""));

        assertEquals("✦ NOVA COMPRA ✦", lines.getFirst(), "the header must be its own line");
        assertEquals(1 + 8, lines.size(), "header + eight face rows");
        assertTrue(lines.get(1).startsWith("████████"), "the anchor line starts with the face");
        assertTrue(lines.get(1).contains("Salkile adquiriu VIP Supremo"));
        assertTrue(lines.get(2).contains("por 49.90 BRL!"), "the following line continues beside the face");
        assertTrue(lines.get(3).contains("Solte GG para comemorar!"));
        // Substituted values, not raw placeholders.
        assertFalse(lines.stream().anyMatch(line -> line.contains("{")));
    }

    @Test
    void celebrationLineCanBeDisabledByRemovingIt() {
        List<String> lines = compose("{head}  {player} bought {product}", settings(""));
        assertFalse(lines.stream().anyMatch(line -> line.contains("GG")));
        assertTrue(lines.getFirst().startsWith("████████  Salkile bought VIP Supremo"));
    }

    @Test
    void noPrefixIsInjectedByTheRenderer() {
        List<String> lines = compose("{head}  {player} bought {product}", settings(""));
        assertFalse(lines.stream().anyMatch(line -> line.contains("[Store]")),
                "the code must not add a [Store] prefix; it belongs to the template");
    }

    @Test
    void templateWithoutHeadRendersAsPlainText() {
        List<String> lines = compose("✦ NOVA COMPRA ✦\n{player} bought {product}", settings(""));
        assertEquals(2, lines.size());
        assertEquals("Salkile bought VIP Supremo", lines.get(1));
    }

    @Test
    void emptyTemplateProducesNothing() {
        assertTrue(compose("   ", settings("")).isEmpty());
    }

    @Test
    void faceOnTheRightPlacesTextFirst() {
        AnnouncementSettings right = new AnnouncementSettings(true, "", "", "", 10, 60, 10, "", "", 0.7f, 1.2f,
                "", "", true, new AnnouncementSettings.Filters(true, List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of()), Map.of(), "right", 2, false, false);
        List<String> lines = compose("{head}  {player} bought {product}", right);
        assertTrue(lines.getFirst().endsWith("████████"));
        assertTrue(lines.getFirst().startsWith("Salkile bought VIP Supremo"));
    }

    @Test
    void secondHeadMarkerIsIgnoredInsteadOfDrawingTheFaceTwice() {
        List<String> lines = compose("{head}  A\n{head}  B", settings(""));
        assertEquals(8, lines.size());
        long maxBlocks = lines.stream().mapToLong(line -> line.chars().filter(c -> c == '█').count()).max().orElse(0);
        assertEquals(8, maxBlocks, "exactly one face is drawn");
    }
}
