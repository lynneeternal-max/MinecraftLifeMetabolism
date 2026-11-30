package com.metabolism.metabolismmod.book.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.metabolism.metabolismmod.MetabolismMod;
import com.metabolism.metabolismmod.book.FoodInfoNetwork;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** A read-only view of a server-authored page. No client configuration or scoring is authoritative. */
public final class FoodBookScreen extends Screen {
    private static final int BOOK_WIDTH = 420;
    // Preserve the proportions of the supplied 1264 x 848 artwork, rounded to GUI pixels.
    private static final int BOOK_HEIGHT = 282;
    private static final float ART_PAGE_SCALE = 128.0F / 169;
    // The cover, binding and page edges are not writable paper. Keep the original content
    // coordinates, but map each page into its own safe area in the supplied artwork.
    private static final PageLayout ART_LEFT_PAGE = new PageLayout(25, 62, 36, ART_PAGE_SCALE);
    private static final PageLayout ART_RIGHT_PAGE = new PageLayout(226, 232, 36, ART_PAGE_SCALE);
    private static final PageLayout PLAIN_LEFT_PAGE = new PageLayout(25, 25, 20, 1);
    private static final PageLayout PLAIN_RIGHT_PAGE = new PageLayout(226, 226, 20, 1);
    private static final int INK = 0xFF473421;
    private static final int MUTED = 0xFF806B50;
    private static final int GREEN = 0xFF356346;
    private static final int RED = 0xFFA43D36;
    private static final long SOUND_COOLDOWN_NANOS = 250_000_000L;
    private static final ResourceLocation BOOK_OPEN_SOUND = ResourceLocation.fromNamespaceAndPath("patchouli", "book_open");
    private static final ResourceLocation BOOK_FLIP_SOUND = ResourceLocation.fromNamespaceAndPath("patchouli", "book_flip");
    // Shared across screen instances so closing and reopening cannot bypass the cooldown.
    private static SoundInstance activeBookSound;
    private static long lastBookSoundAt;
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
        if (minecraft.level == null || minecraft.player == null || minecraft.getConnection() == null) return;
        if (minecraft.screen instanceof FoodBookScreen screen) {
            if (!data.getBoolean("open") && screen.pendingPage >= 0
                    && data.getInt("page") != Math.min(screen.pendingPage, Math.max(0, data.getInt("pages") - 1))) return;
            boolean turnedPage = !data.getBoolean("open") && data.getBoolean("valid")
                    && screen.page() != Math.max(0, data.getInt("page"));
            screen.data = data.copy();
            screen.pendingPage = -1;
            if (turnedPage) playBookSound(BOOK_FLIP_SOUND, SoundEvents.BOOK_PAGE_TURN);
        } else if (data.getBoolean("open")) {
            minecraft.setScreen(new FoodBookScreen(data));
            playBookSound(BOOK_OPEN_SOUND, SoundEvents.BOOK_PUT);
        }
    }

    private static void playBookSound(ResourceLocation preferred, SoundEvent fallback) {
        var sounds = Minecraft.getInstance().getSoundManager();
        long now = System.nanoTime();
        if ((lastBookSoundAt != 0 && now - lastBookSoundAt < SOUND_COOLDOWN_NANOS)
                || (activeBookSound != null && sounds.isActive(activeBookSound))) return;
        // Use Patchouli's distinct recordings when available, without a required mod dependency.
        SoundEvent sound = BuiltInRegistries.SOUND_EVENT.getOptional(preferred)
                .filter(event -> sounds.getSoundEvent(event.getLocation()) != null).orElse(fallback);
        activeBookSound = SimpleSoundInstance.forUI(sound, 1.0F);
        lastBookSoundAt = now;
        sounds.play(activeBookSound);
    }

    public static void invalidate() {
        if (Minecraft.getInstance().screen instanceof FoodBookScreen screen) {
            screen.data.putBoolean("valid", false);
            screen.data.putString("error", "tooltip.mlmetabolism.food.loading");
            screen.refreshTicks = 39;
        }
    }
    @Override public void removed() { FoodInfoNetwork.closePage(); }
    @Override
    protected void init() {
        customBackground = minecraft.getResourceManager().getResource(BACKGROUND).isPresent();
        // Enlarge the illustrated book when space permits, preserving normal text/icon size.
        float preferredScale = customBackground ? 1.0F / ART_PAGE_SCALE : 1.0F;
        scale = Math.min(preferredScale, Math.min((width - 12.0F) / BOOK_WIDTH, (height - 12.0F) / BOOK_HEIGHT));
        scale = Math.max(0.1F, scale);
        left = (width - BOOK_WIDTH * scale) / 2;
        top = (height - BOOK_HEIGHT * scale) / 2;
    }

    @Override
    public void tick() {
        if (++refreshTicks >= 40) {
            refreshTicks = 0;
            FoodInfoNetwork.requestPage(pendingPage >= 0 ? pendingPage : page());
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
        for (int side = 0; side < 2; side++) {
            PageLayout layout = pageLayout(side);
            double contentX = layout.contentX(bookX), contentY = layout.contentY(bookY);
            graphics.pose().pushPose();
            layout.apply(graphics.pose());
            if (side == 0) line(graphics, title, 25, 20, INK);
            else line(graphics, text("page", page() + 1, pages()), 226, 20, MUTED);
            if (!data.getBoolean("valid")) {
                if (side == 0) paragraph(graphics, Component.translatable(data.getString("error")), 28, 60, 160, RED);
            } else if (page() == 0) {
                renderNutrition(graphics, side);
            } else {
                renderMilestones(graphics, side);
                List<Component> hovered = renderFoods(graphics, side, contentX, contentY);
                if (!hovered.isEmpty()) tooltip = hovered;
            }
            renderNavigation(graphics, side, contentX, contentY);
            graphics.pose().popPose();
        }
        graphics.pose().popPose();
        if (!tooltip.isEmpty()) renderFoodTooltip(graphics, tooltip, mouseX, mouseY);
    }

    private void renderBook(GuiGraphics graphics) {
        if (customBackground) {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            graphics.blit(BACKGROUND, 0, 0, 0, 0, BOOK_WIDTH, BOOK_HEIGHT, BOOK_WIDTH, BOOK_HEIGHT);
            RenderSystem.disableBlend();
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

    private void renderNutrition(GuiGraphics graphics, int side) {
        CompoundTag daily = data.getCompound("daily");
        if (side == 0) {
            renderDailyNutrition(graphics, daily);
            return;
        }
        CompoundTag advice = data.getCompound("advice");
        line(graphics, text("needed"), 226, 48, INK);
        if (advice.getBoolean("feasible")) {
            line(graphics, text("add_energy", number(advice.getDouble("additional_kcal"))), 226, 66, GREEN);
            line(graphics, text("add_carbohydrates", number(advice.getDouble("carbohydrates_g"))), 226, 83, INK);
            line(graphics, text("add_protein", number(advice.getDouble("protein_g"))), 226, 97, INK);
            line(graphics, text("add_fat", number(advice.getDouble("fat_g"))), 226, 111, INK);
            line(graphics, text("add_vitamins", number(advice.getDouble("vitamins"))), 226, 125, INK);
            paragraph(graphics, text("advice_note"), 226, 143, 169, 35, MUTED);
        } else {
            paragraph(graphics, text("advice_unavailable"), 226, 68, 169, 110, RED);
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
        } else if (data.getBoolean("intake_balanced")) {
            status = text("balanced");
            statusColor = GREEN;
        } else {
            status = text("unbalanced");
        }
        paragraph(graphics, status, 226, 184, 169, 30, statusColor);
        paragraph(graphics, text("reward_note", data.getInt("haste_level"), data.getInt("speed_level"),
                data.getInt("resistance_level")), 226, 220, 169, 26, MUTED);
    }

    private void renderDailyNutrition(GuiGraphics graphics, CompoundTag daily) {
        line(graphics, text("today", daily.getLong("game_day")), 25, 48, INK);
        nutrient(graphics, "carbohydrates", daily.getDouble("carbohydrates_g"), data.getCompound("carbohydrates_range"), 68, 0xFFB79049);
        nutrient(graphics, "protein", daily.getDouble("protein_g"), data.getCompound("protein_range"), 98, 0xFFB36A58);
        nutrient(graphics, "fat", daily.getDouble("fat_g"), data.getCompound("fat_range"), 128, 0xFFC1A741);
        line(graphics, text("vitamins_value", number(daily.getDouble("vitamins")), number(data.getDouble("vitamin_target"))), 25, 161, INK);
        progress(graphics, 25, 174, 169, daily.getDouble("vitamins") / data.getDouble("vitamin_target"), GREEN);
        double countedKcal = data.getDouble("counted_kcal");
        line(graphics, text("energy_value", number(countedKcal), number(data.getDouble("minimum_kcal"))), 25, 188, INK);
        progress(graphics, 25, 201, 169, countedKcal / data.getDouble("minimum_kcal"), GREEN);
        line(graphics, text("other_energy", number(daily.getDouble("other_kcal"))), 25, 214, MUTED);
        line(graphics, text(data.getBoolean("include_other_kcal") ? "other_counted" : "other_uncounted"), 25, 227, MUTED);
    }

    private void nutrient(GuiGraphics graphics, String name, double grams, CompoundTag range, int y, int color) {
        double ratio = range.getDouble("ratio"), low = range.getDouble("low"), high = range.getDouble("high");
        line(graphics, text("macro_value", text(name), number(grams), number(ratio * 100)), 25, y, INK);
        int x = 25, w = 90;
        progress(graphics, x, y + 14, w, ratio, color);
        graphics.fill(x + (int)(w * low), y + 12, x + (int)(w * low) + 1, y + 20, GREEN);
        graphics.fill(x + (int)(w * high), y + 12, x + (int)(w * high) + 1, y + 20, GREEN);
        line(graphics, text("ratio_range", (int)(low * 100), (int)(high * 100)), 122, y + 12,
                range.getBoolean("within") ? GREEN : RED);
    }

    private void renderMilestones(GuiGraphics graphics, int side) {
        if (side == 0) {
            renderEarnedHearts(graphics);
            return;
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
    }

    private void renderEarnedHearts(GuiGraphics graphics) {
        long hearts = data.getLong("hearts");
        line(graphics, text("milestones", hearts), 25, 48, INK);
        long first = Math.max(1, hearts - 3);
        for (int i = 0; i < 7; i++) {
            long milestone = first + i;
            int x = 30 + i * 23;
            heart(graphics, x, 67, milestone <= hearts ? RED : 0xFFC6B494);
            centeredLine(graphics, Component.literal(Long.toString(milestone)), x - 4, 82, 20, MUTED);
        }
        line(graphics, text("discovery", data.getInt("discovered"), data.getInt("total_foods")), 25, 102, MUTED);
    }

    private List<Component> renderFoods(GuiGraphics graphics, int side, double mouseX, double mouseY) {
        if (!data.getBoolean("database_ready")) {
            if (side == 0) paragraph(graphics, text("database_loading"), 25, 130, 169, MUTED);
            return List.of();
        }
        ListTag foods = data.getList("foods", Tag.TAG_COMPOUND);
        List<Component> hovered = List.of();
        for (int i = side * 20; i < Math.min((side + 1) * 20, foods.size()); i++) {
            CompoundTag food = foods.getCompound(i);
            int slot = i % 20;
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
        if (side == 0) line(graphics, text("hover_hint"), 25, 237, MUTED);
        return hovered;
    }

    private List<Component> tooltip(CompoundTag food, ItemStack stack) {
        List<Component> lines = new ArrayList<>();
        lines.add(stack.getHoverName());
        if (!food.getBoolean("unlocked")) return lines;
        if (food.getBoolean("content_dependent")) {
            lines.add(text("eaten", food.getLong("count")).withStyle(ChatFormatting.GRAY));
            lines.add(text("content_dependent").withStyle(ChatFormatting.GOLD)); return lines;
        }
        FoodInfoText.appendDetails(lines, food);
        if (food.getBoolean("catalog_preview")) lines.add(text("catalog_preview").withStyle(ChatFormatting.DARK_GRAY));
        return lines;
    }

    private static ItemStack displayStack(CompoundTag food) {
        ResourceLocation id = ResourceLocation.tryParse(food.getString("id"));
        return id == null ? ItemStack.EMPTY : BuiltInRegistries.ITEM.get(id).getDefaultInstance();
    }

    private void renderNavigation(GuiGraphics graphics, int side, double mouseX, double mouseY) {
        if (side == 0) {
            navigation(graphics, text("previous"), 25, 252, 56, page() > 0, mouseX, mouseY);
            navigation(graphics, text("nutrition_tab"), 89, 252, 60, page() != 0, mouseX, mouseY);
        } else {
            navigation(graphics, text("close"), 270, 252, 55, true, mouseX, mouseY);
            navigation(graphics, text("next"), 339, 252, 56, page() + 1 < pages(), mouseX, mouseY);
        }
    }

    private void navigation(GuiGraphics graphics, Component label, int x, int y, int w,
                            boolean active, double mouseX, double mouseY) {
        if (active && inside(mouseX, mouseY, x, y - 2, w, 15)) graphics.fill(x, y - 2, x + w, y + 11, 0xFFCBB38A);
        centeredLine(graphics, label, x, y + 2, w, active ? INK : 0xFFA69375);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            double bookX = (mouseX - left) / scale, bookY = (mouseY - top) / scale;
            PageLayout layout = pageLayout(0);
            double x = layout.contentX(bookX), y = layout.contentY(bookY);
            if (inside(x, y, 25, 250, 56, 15)) { turnTo(page() - 1); return true; }
            if (inside(x, y, 89, 250, 60, 15)) { turnTo(0); return true; }
            layout = pageLayout(1);
            x = layout.contentX(bookX);
            y = layout.contentY(bookY);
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
            FoodInfoNetwork.requestPage(target);
        }
    }

    private int page() { return Math.max(0, data.getInt("page")); }
    private int pages() { return Math.max(1, data.getInt("pages")); }
    private PageLayout pageLayout(int side) {
        return customBackground ? (side == 0 ? ART_LEFT_PAGE : ART_RIGHT_PAGE)
                : (side == 0 ? PLAIN_LEFT_PAGE : PLAIN_RIGHT_PAGE);
    }

    private record PageLayout(int contentLeft, float paperLeft, float paperTop, float scale) {
        void apply(PoseStack pose) {
            pose.translate(paperLeft, paperTop, 0);
            pose.scale(scale, scale, 1);
            pose.translate(-contentLeft, -20, 0);
        }

        double contentX(double bookX) { return (bookX - paperLeft) / scale + contentLeft; }
        double contentY(double bookY) { return (bookY - paperTop) / scale + 20; }
    }

    private void centeredLine(GuiGraphics graphics, Component component, int x, int y, int width, int color) {
        int textWidth = font.width(component);
        float textScale = Math.min(1.0F, (float) width / Math.max(1, textWidth));
        graphics.pose().pushPose();
        graphics.pose().translate(x + (width - textWidth * textScale) / 2, y, 0);
        graphics.pose().scale(textScale, textScale, 1);
        graphics.drawString(font, component, 0, 0, color, false);
        graphics.pose().popPose();
    }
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
        paragraph(graphics, component, x, y, wrap, Math.max(1, 246 - y), color);
    }
    private void paragraph(GuiGraphics graphics, Component component, int x, int y, int wrap, int maxHeight, int color) {
        List<FormattedCharSequence> lines = font.split(component, wrap);
        float textScale = Math.min(1.0F, (float) maxHeight / Math.max(1, lines.size() * 10));
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0);
        graphics.pose().scale(textScale, textScale, 1);
        for (int i = 0; i < lines.size(); i++) {
            graphics.drawString(font, lines.get(i), 0, i * 10, color, false);
        }
        graphics.pose().popPose();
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

}
