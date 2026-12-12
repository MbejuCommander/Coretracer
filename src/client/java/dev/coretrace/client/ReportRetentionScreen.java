package dev.coretrace.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Global retention for locally generated error reports. */
final class ReportRetentionScreen extends BaseScreen {
    private boolean enabled;
    private String days;
    private String error = "";
    private EditBox daysField;

    ReportRetentionScreen(Screen parent) {
        super(parent, "reports.title");
        enabled = mod.config().autoDeleteReports;
        days = Integer.toString(mod.config().reportRetentionDays);
    }

    @Override protected void init() {
        if (daysField != null) days = daysField.getValue();
        super.init();
        button(tr("reports.auto_delete", yes(enabled)), left, 65, panelWidth,
                () -> { enabled = !enabled; rebuildWidgets(); })
                .setTooltip(Tooltip.create(Component.literal(tr("reports.auto_delete_hint"))));
        daysField = field(tr("reports.days"), days, left, 118, panelWidth, 5);
        daysField.setHint(Component.literal("14"));
        daysField.setTooltip(Tooltip.create(Component.literal(tr("reports.days_hint"))));
        button(tr("ui.save_back"), left, height - 28, panelWidth, this::save);
    }

    private void save() {
        days = daysField.getValue();
        int value;
        try {
            value = days.isBlank() ? 14 : Integer.parseInt(days.strip());
            if (value < 1 || value > 36500) throw new NumberFormatException();
        } catch (NumberFormatException invalid) {
            error = "reports.invalid_days";
            return;
        }
        mod.config().autoDeleteReports = enabled;
        mod.config().reportRetentionDays = value;
        mod.saveConfig();
        mod.pruneReportsSoon();
        onClose();
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mx, int my, float delta) {
        super.extractRenderState(graphics, mx, my, delta);
        label(graphics, tr("reports.days"), left, 102, panelWidth, 0xFFB8C9D9);
        if (!error.isEmpty()) label(graphics, tr(error), left, 150, panelWidth, 0xFFFF9494);
    }
}
