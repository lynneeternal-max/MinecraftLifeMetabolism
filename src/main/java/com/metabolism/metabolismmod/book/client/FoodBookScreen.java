package com.metabolism.metabolismmod.book.client;

import com.metabolism.metabolismmod.MetabolismMod;
import com.metabolism.metabolismmod.book.FoodBookNetwork;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** A read-only view of a server-authored page. No client configuration or scoring is authoritative. */
public final class FoodBookScreen extends Screen {
    private static final int BOOK_WIDTH = 420;
    private static final int BOOK_HEIGHT = 280;
    private static final int INK = 0xFF473421;
    private static final int MUTED = 0xFF806B50;
    private static final int GREEN = 0xFF356346;
    private static final int RED = 0xFFA43D36;
    private static final ResourceLocation BACKGROUND = ResourceLocation.fromNamespaceAndPath(
            MetabolismMod.MODID, "textures/gui/food_book.png");
    private CompoundTag data;
    private int refreshTicks;
    private int pendingPage = -1;
    private float scale;
    private float left;
    private float top;
    private boolean customBackground;

    private FoodBookScreen(CompoundTag data) {
        super(text("title"));
        this.data = data.copy();
    }

    /** Delayed refresh packets must never reopen a book the player has closed. */
    public static void receive(CompoundTag data) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen instanceof FoodBookScreen screen) {
            if (!data.getBoolean("open") && screen.pendingPage >= 0
                    && data.getInt("page") != Math.min(screen.pendingPage, Math.max(0, data.getInt("pages") - 1))) return;
            screen.data = data.copy();
            screen.pendingPage = -1;
        } else if (data.getBoolean("open")) {
            minecraft.setScreen(new FoodBookScreen(data));
        }
    }

    @Override
    protected void init() {
        scale = Math.min(1.0F, Math.min((width - 12.0F) / BOOK_WIDTH, (height - 12.0F) / BOOK_HEIGHT));
        scale = Math.max(0.1F, scale);
        left = (width - BOOK_WIDTH * scale) / 2;
        top = (height - BOOK_HEIGHT * scale) / 2;
        customBackground = minecraft.getResourceManager().getResource(BACKGROUND).isPresent();
    }

    @Override
    public void tick() {
        if (++refreshTicks >= 40) {
            refreshTicks = 0;
            FoodBookNetwork.requestPage(pendingPage >= 0 ? pendingPage : page());
        }
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0x990D1412);
        double bookX = (mouseX - left) / scale;
        double bookY = (mouseY - top) / scale;
        List<Component> tooltip = List.of();
        graphics.pose().pushPose();
        graphics.pose().translate(left, top, 0);
        graphics.pose().scale(scale, scale, 1);
        renderBook(graphics);
        graphics.drawCenteredString(font, title, BOOK_WIDTH / 2, 20, INK);
        if (!data.getBoolean("valid")) {
            paragraph(graphics, Component.translatable(data.getString("error")), 28, 60, 160, RED);
        } else if (page() == 0) {
            renderNutrition(graphics);
        } else {
            renderMilestones(graphics);
            tooltip = renderFoods(graphics, bookX, bookY);
        }
        renderNavigation(graphics, bookX, bookY);
        graphics.pose().popPose();
        if (!tooltip.isEmpty()) renderFoodTooltip(graphics, tooltip, mouseX, mouseY);
    }

    private void renderBook(GuiGraphics graphics) {
        if (customBackground) {
            graphics.blit(BACKGROUND, 0, 0, 0, 0, BOOK_WIDTH, BOOK_HEIGHT, BOOK_WIDTH, BOOK_HEIGHT);
            return;
        }
        graphics.fill(5, 8, 416, 277, 0x66000000);
        graphics.fill(0, 3, 420, 272, 0xFF583E30);
        graphics.fill(5, 0, 415, 269, 0xFF78533D);
        graphics.fill(10, 5, 207, 263, 0xFFE7D6AF);
        graphics.fill(213, 5, 410, 263, 0xFFF2E5C8);
        graphics.fill(14, 8, 201, 259, 0xFFF2E5C8);
        graphics.fill(204, 7, 207, 262, 0xFFCBB58D);
        graphics.fill(207, 5, 213, 264, 0xFF9C7A57);
        graphics.fill(213, 7, 216, 262, 0xFFD9C39A);
        graphics.fill(24, 37, 195, 38, 0xFFC3A77D);
        graphics.fill(225, 37, 396, 38, 0xFFC3A77D);
    }

    private void renderNutrition(GuiGraphics graphics) {
        CompoundTag daily = data.getCompound("daily");
        CompoundTag advice = data.getCompound("advice");
        double carb = daily.getDouble("carbohydrates_g");
        double protein = daily.getDouble("protein_g");
        double fat = daily.getDouble("fat_g");
        double kcal = 4 * carb + 4 * protein + 9 * fat;
        line(graphics, text("today", daily.getLong("game_day")), 25, 48, INK);
        nutrient(graphics, "carbohydrates", carb, kcal > 0 ? 4 * carb / kcal : 0, .50, .65, 68, 0xFFB79049);
        nutrient(graphics, "protein", protein, kcal > 0 ? 4 * protein / kcal : 0, .10, .35, 98, 0xFFB36A58);
        nutrient(graphics, "fat", fat, kcal > 0 ? 9 * fat / kcal : 0, .20, .35, 128, 0xFFC1A741);
        line(graphics, text("vitamins_value", number(daily.getDouble("vitamins")), number(data.getDouble("vitamin_target"))), 25, 161, INK);
        progress(graphics, 25, 174, 169, daily.getDouble("vitamins") / data.getDouble("vitamin_target"), GREEN);
        double countedKcal = kcal + (data.getBoolean("include_other_kcal") ? daily.getDouble("other_kcal") : 0);
        line(graphics, text("energy_value", number(countedKcal), number(data.getDouble("minimum_kcal"))), 25, 188, INK);
        progress(graphics, 25, 201, 169, countedKcal / data.getDouble("minimum_kcal"), GREEN);
        line(graphics, text("other_energy", number(daily.getDouble("other_kcal"))), 25, 214, MUTED);
        line(graphics, text(data.getBoolean("include_other_kcal") ? "other_counted" : "other_uncounted"), 25, 227, MUTED);

        line(graphics, text("needed"), 226, 48, INK);
        if (advice.getBoolean("feasible")) {
            line(graphics, text("add_energy", number(advice.getDouble("additional_kcal"))), 226, 66, GREEN);
            line(graphics, text("add_carbohydrates", number(advice.getDouble("carbohydrates_g"))), 226, 83, INK);
            line(graphics, text("add_protein", number(advice.getDouble("protein_g"))), 226, 97, INK);
            line(graphics, text("add_fat", number(advice.getDouble("fat_g"))), 226, 111, INK);
            line(graphics, text("add_vitamins", number(advice.getDouble("vitamins"))), 226, 125, INK);
            paragraph(graphics, text("advice_note"), 226, 143, 169, MUTED);
        } else {
            paragraph(graphics, text("advice_unavailable"), 226, 68, 169, RED);
        }
        long unknown = daily.getLong("unknown_consumptions");
        Component status;
        int statusColor = MUTED;
        if (unknown > 0) {
            status = text("unknown_day", unknown);
            statusColor = RED;
        } else if (!data.getBoolean("rewards_enabled")) {
            status = text("rewards_disabled");
        } else if (!data.getBoolean("reward_eligible")) {
            status = text("mode_ineligible");
        } else if (data.getBoolean("balanced")) {
            status = text("balanced");
            statusColor = GREEN;
        } else {
            status = text("unbalanced");
        }
        paragraph(graphics, status, 226, 184, 169, statusColor);
        paragraph(graphics, text("reward_note", data.getInt("haste_level"), data.getInt("speed_level"),
                data.getInt("resistance_level")), 226, 220, 169, MUTED);
    }

    private void nutrient(GuiGraphics graphics, String name, double grams, double ratio,
                          double low, double high, int y, int color) {
        line(graphics, text("macro_value", text(name), number(grams), number(ratio * 100)), 25, y, INK);
        int x = 25, w = 90;
        progress(graphics, x, y + 14, w, ratio, color);
        graphics.fill(x + (int)(w * low), y + 12, x + (int)(w * low) + 1, y + 20, GREEN);
        graphics.fill(x + (int)(w * high), y + 12, x + (int)(w * high) + 1, y + 20, GREEN);
        line(graphics, text("ratio_range", (int)(low * 100), (int)(high * 100)), 122, y + 12,
                ratio >= low - 1e-12 && ratio <= high + 1e-12 ? GREEN : RED);
    }

    private void renderMilestones(GuiGraphics graphics) {
        long hearts = data.getLong("hearts");
        line(graphics, text("milestones", hearts), 25, 48, INK);
        long first = Math.max(1, hearts - 3);
        for (int i = 0; i < 7; i++) {
            long milestone = first + i;
            int x = 30 + i * 23;
            heart(graphics, x, 67, milestone <= hearts ? RED : 0xFFC6B494);
            graphics.drawCenteredString(font, Component.literal(Long.toString(milestone)), x + 5, 82, MUTED);
        }
        line(graphics, text("health", number(data.getDouble("health")), number(data.getDouble("max_health"))), 226, 48, INK);
        double xp = data.getDouble("growth_xp");
        double next = data.getDouble("next_heart_xp");
        double previous = data.getDouble("previous_heart_xp");
        if (Double.isFinite(next)) {
            line(graphics, text("next_heart", number(Math.max(0, next - xp))), 226, 65, GREEN);
            progress(graphics, 226, 95, 169, next > previous ? (xp - previous) / (next - previous) : 1, RED);
        } else {
            line(graphics, text("next_unavailable"), 226, 65, MUTED);
        }
        line(graphics, text("total_xp", number(xp)), 226, 81, INK);
        line(graphics, text("discovery", data.getInt("discovered"), data.getInt("total_foods")), 25, 102, MUTED);
    }

    private List<Component> renderFoods(GuiGraphics graphics, double mouseX, double mouseY) {
        if (!data.getBoolean("database_ready")) {
            paragraph(graphics, text("database_loading"), 25, 130, 170, MUTED);
            return List.of();
        }
        ListTag foods = data.getList("foods", Tag.TAG_COMPOUND);
        List<Component> hovered = List.of();
        for (int i = 0; i < Math.min(40, foods.size()); i++) {
            CompoundTag food = foods.getCompound(i);
            int side = i / 20, slot = i % 20;
            int x = 30 + side * 201 + (slot % 5) * 32;
            int y = 122 + (slot / 5) * 28;
            boolean hover = inside(mouseX, mouseY, x - 2, y - 2, 24, 24);
            graphics.fill(x - 2, y - 2, x + 22, y + 22, hover ? 0xFFAD9164 : 0xFFD9C7A2);
            ItemStack stack = displayStack(food);
            if (food.getBoolean("unlocked")) {
                graphics.fill(x, y, x + 20, y + 20, 0xFFEADBBC);
                graphics.renderItem(stack, x + 2, y + 2);
            } else {
                graphics.fill(x, y, x + 20, y + 20, 0xFF171A18);
                graphics.drawCenteredString(font, text("unknown_icon"), x + 10, y + 6, 0xFFE8DDC5);
            }
            if (hover) hovered = tooltip(food, stack);
        }
        line(graphics, text("hover_hint"), 25, 237, MUTED);
        return hovered;
    }

    private List<Component> tooltip(CompoundTag food, ItemStack stack) {
        List<Component> lines = new ArrayList<>();
        lines.add(stack.getHoverName());
        // Never call the item's default tooltip: unknown foods reveal only their translated name.
        if (!food.getBoolean("unlocked")) return lines;
        lines.add(text("eaten", food.getLong("count")).withStyle(ChatFormatting.GRAY));
        if (food.getBoolean("content_dependent")) {
            lines.add(text("content_dependent").withStyle(ChatFormatting.GOLD));
            return lines;
        }
        double portion = food.getDouble("portion");
        if (food.getBoolean("growth_known")) {
            lines.add(text("next_xp", precise(food.getDouble("next_xp"))).withStyle(ChatFormatting.DARK_GREEN));
            lines.add(text("base_xp", precise(food.getDouble("base_xp"))).withStyle(ChatFormatting.GRAY));
            lines.add(text("lifetime", number(food.getDouble("lifetime_multiplier") * 100)).withStyle(ChatFormatting.GRAY));
            if (food.getString("status").equals("provisional")) lines.add(text("provisional").withStyle(ChatFormatting.GOLD));
        } else {
            lines.add(text("growth_unknown").withStyle(ChatFormatting.GOLD));
        }
        lines.add(text("portion", precise(portion)).withStyle(ChatFormatting.GRAY));
        lines.add(text(food.getBoolean("time_exempt") ? "time_exempt" : "time_multiplier",
                precise(food.getDouble("time_multiplier"))).withStyle(ChatFormatting.GRAY));
        if (food.contains("nutrition", Tag.TAG_COMPOUND)) {
            CompoundTag nutrition = food.getCompound("nutrition");
            double carbs = nutrition.getDouble("carbohydrates_g") * portion;
            double protein = nutrition.getDouble("protein_g") * portion;
            double fat = nutrition.getDouble("fat_g") * portion;
            lines.add(text("portion_nutrition").withStyle(ChatFormatting.YELLOW));
            lines.add(text("tooltip_carbohydrates", precise(carbs)));
            lines.add(text("tooltip_protein", precise(protein)));
            lines.add(text("tooltip_fat", precise(fat)));
            lines.add(text("tooltip_vitamins", precise(nutrition.getDouble("vitamins") * portion)));
            lines.add(text("tooltip_energy", precise(4 * carbs + 4 * protein + 9 * fat)));
            lines.add(text("tooltip_other", precise(nutrition.getDouble("other_kcal") * portion)));
        } else {
            lines.add(text("nutrition_unknown").withStyle(ChatFormatting.GOLD));
        }
        if (food.getBoolean("catalog_preview")) lines.add(text("catalog_preview").withStyle(ChatFormatting.DARK_GRAY));
        return lines;
    }

    private static ItemStack displayStack(CompoundTag food) {
        ResourceLocation id = ResourceLocation.tryParse(food.getString("id"));
        return id == null ? ItemStack.EMPTY : BuiltInRegistries.ITEM.get(id).getDefaultInstance();
    }

    private void renderNavigation(GuiGraphics graphics, double mouseX, double mouseY) {
        navigation(graphics, text("previous"), 25, 252, 56, page() > 0, mouseX, mouseY);
        navigation(graphics, text("nutrition_tab"), 89, 252, 60, page() != 0, mouseX, mouseY);
        graphics.drawCenteredString(font, text("page", page() + 1, pages()), 210, 254, MUTED);
        navigation(graphics, text("close"), 270, 252, 55, true, mouseX, mouseY);
        navigation(graphics, text("next"), 339, 252, 56, page() + 1 < pages(), mouseX, mouseY);
    }

    private void navigation(GuiGraphics graphics, Component label, int x, int y, int w,
                            boolean active, double mouseX, double mouseY) {
        if (active && inside(mouseX, mouseY, x, y - 2, w, 15)) graphics.fill(x - 2, y - 2, x + w, y + 11, 0xFFCBB38A);
        graphics.drawCenteredString(font, label, x + w / 2, y + 2, active ? INK : 0xFFA69375);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            double x = (mouseX - left) / scale, y = (mouseY - top) / scale;
            if (inside(x, y, 25, 250, 56, 15)) { turnTo(page() - 1); return true; }
            if (inside(x, y, 89, 250, 60, 15)) { turnTo(0); return true; }
            if (inside(x, y, 270, 250, 55, 15)) { onClose(); return true; }
            if (inside(x, y, 339, 250, 56, 15)) { turnTo(page() + 1); return true; }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY != 0) { turnTo(page() + (scrollY > 0 ? -1 : 1)); return true; }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        switch (keyCode) {
            case GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_PAGE_UP -> { turnTo(page() - 1); return true; }
            case GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_PAGE_DOWN -> { turnTo(page() + 1); return true; }
            case GLFW.GLFW_KEY_HOME -> { turnTo(0); return true; }
            case GLFW.GLFW_KEY_END -> { turnTo(pages() - 1); return true; }
            default -> { return super.keyPressed(keyCode, scanCode, modifiers); }
        }
    }

    private void turnTo(int requested) {
        int target = Math.max(0, Math.min(pages() - 1, requested));
        if (target != page() && pendingPage < 0) {
            pendingPage = target;
            refreshTicks = 0;
            FoodBookNetwork.requestPage(target);
        }
    }

    private int page() { return Math.max(0, data.getInt("page")); }
    private int pages() { return Math.max(1, data.getInt("pages")); }
    private void line(GuiGraphics graphics, Component component, int x, int y, int color) {
        int available = (x < BOOK_WIDTH / 2 ? 194 : 395) - x;
        int textWidth = font.width(component);
        if (textWidth > available && available > 0) {
            float textScale = (float) available / textWidth;
            graphics.pose().pushPose();
            graphics.pose().translate(x, y, 0);
            graphics.pose().scale(textScale, textScale, 1);
            graphics.drawString(font, component, 0, 0, color, false);
            graphics.pose().popPose();
            return;
        }
        graphics.drawString(font, component, x, y, color, false);
    }

    /** Keep the full nutritional tooltip inside small windows, including long translated item names. */
    private void renderFoodTooltip(GuiGraphics graphics, List<Component> components, int mouseX, int mouseY) {
        List<FormattedCharSequence> lines = new ArrayList<>();
        int wrap = Math.max(120, Math.min(300, width - 24));
        int tooltipWidth = 0;
        for (Component component : components) {
            for (FormattedCharSequence line : font.split(component, wrap)) {
                lines.add(line);
                tooltipWidth = Math.max(tooltipWidth, font.width(line));
            }
        }
        int tooltipHeight = lines.size() * 10;
        float tooltipScale = Math.min(1, Math.min((height - 12F) / (tooltipHeight + 8),
                (width - 12F) / (tooltipWidth + 8)));
        float actualWidth = (tooltipWidth + 8) * tooltipScale;
        float actualHeight = (tooltipHeight + 8) * tooltipScale;
        float x = mouseX + 12;
        if (x + actualWidth > width - 4) x = mouseX - actualWidth - 12;
        x = Math.max(4, x);
        float y = Math.max(4, Math.min(mouseY - 12, height - actualHeight - 4));
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 400);
        graphics.pose().scale(tooltipScale, tooltipScale, 1);
        graphics.fill(0, 0, tooltipWidth + 8, tooltipHeight + 8, 0xF0100010);
        graphics.fill(0, 0, tooltipWidth + 8, 1, 0xFF665599);
        graphics.fill(0, tooltipHeight + 7, tooltipWidth + 8, tooltipHeight + 8, 0xFF443366);
        graphics.fill(0, 1, 1, tooltipHeight + 7, 0xFF665599);
        graphics.fill(tooltipWidth + 7, 1, tooltipWidth + 8, tooltipHeight + 7, 0xFF443366);
        for (int i = 0; i < lines.size(); i++) graphics.drawString(font, lines.get(i), 4, 4 + i * 10, 0xFFFFFFFF, false);
        graphics.pose().popPose();
    }
    private void paragraph(GuiGraphics graphics, Component component, int x, int y, int wrap, int color) {
        for (FormattedCharSequence line : font.split(component, wrap)) {
            graphics.drawString(font, line, x, y, color, false);
            y += 10;
        }
    }
    private static void progress(GuiGraphics graphics, int x, int y, int width, double amount, int color) {
        graphics.fill(x, y, x + width, y + 5, 0xFFCBBB9C);
        if (Double.isFinite(amount)) graphics.fill(x, y, x + (int)(width * Math.clamp(amount, 0, 1)), y + 5, color);
    }
    private static void heart(GuiGraphics graphics, int x, int y, int color) {
        graphics.fill(x + 1, y, x + 4, y + 2, color);
        graphics.fill(x + 6, y, x + 9, y + 2, color);
        graphics.fill(x, y + 2, x + 10, y + 5, color);
        graphics.fill(x + 1, y + 5, x + 9, y + 6, color);
        graphics.fill(x + 2, y + 6, x + 8, y + 7, color);
        graphics.fill(x + 3, y + 7, x + 7, y + 8, color);
        graphics.fill(x + 4, y + 8, x + 6, y + 9, color);
    }
    private static boolean inside(double x, double y, int left, int top, int width, int height) {
        return x >= left && x < left + width && y >= top && y < top + height;
    }
    private static net.minecraft.network.chat.MutableComponent text(String key, Object... values) {
        return Component.translatable("screen.mlmetabolism.food_book." + key, values);
    }
    private static String number(double value) { return String.format(Locale.ROOT, "%.1f", value); }
    /** Keep small positive XP/nutrition visible instead of rounding it to zero. */
    private static String precise(double value) {
        return value > 0 && value < .01 ? String.format(Locale.ROOT, "%.3g", value)
                : String.format(Locale.ROOT, "%.2f", value);
    }
}
