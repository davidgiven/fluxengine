package com.cowlark.fluxengine.gui;

import static com.cowlark.fluxengine.gui.PreferencesReaderWriter.WORKFLOW;
import static com.cowlark.fluxengine.gui.UiUtils.EDT_EXECUTOR;
import static com.cowlark.fluxengine.gui.UiUtils.createSplitButton;
import static com.cowlark.fluxengine.gui.UiUtils.sizePts;
import static swingtree.UI.Axis.HORIZONTAL;
import static swingtree.UIFactoryMethods.button;
import static swingtree.UIFactoryMethods.comboBox;
import static swingtree.UIFactoryMethods.label;
import static swingtree.UIFactoryMethods.of;
import static swingtree.UIFactoryMethods.panel;
import static swingtree.UIFactoryMethods.scrollPane;
import static swingtree.UIFactoryMethods.splitPane;
import static swingtree.UIFactoryMethods.tab;
import static swingtree.UIFactoryMethods.tabbedPane;
import static swingtree.UILayoutConstants.BOTTOM;
import static swingtree.UILayoutConstants.TOP;

import com.cowlark.fluxengine.gui.UiUtils.SplitPanelAction;
import io.reactivex.rxjava3.disposables.Disposable;
import org.jspecify.annotations.NonNull;
import sprouts.From;
import sprouts.Val;
import sprouts.Var;
import sprouts.Viewable;
import swingtree.UI;
import swingtree.UI.Axis;
import swingtree.UIForPanel;
import swingtree.UIForSplitPane;
import swingtree.UIForTabbedPane;
import swingtree.api.mvvm.ViewSupplier;

import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import java.awt.Color;
import java.awt.Toolkit;
import java.net.URL;

public class ApplicationFrame extends JFrame
{
    /* Fixed size of the workflow card area, so that switching between
     * workflows does not shift the surrounding controls. */
    private static final int CARD_WIDTH_PTS = 430;
    private static final int CARD_HEIGHT_PTS = 40;

    private final ConfigurationPanel configurationPanel;
    private final VisualiserPanel visualiserPanel;
    private final ImagePanel imagePanel;
    private final LogPanel logPanel;
    private final FluxPanel fluxPanel;
    private final SummaryPanel summaryPanel;
    private final FilesystemPanel filesystemPanel;
    private final FormatEditorPanel formatEditorPanel;
    private final JTabbedPane centreTabs;
    private final ImageViewModel model;
    private final Var<Workflow> currentWorkflow;
    private Disposable fluxViewSubscription;

    ApplicationFrame(ImageViewModel model, PreferencesReaderWriter preferences)
    {
        this.model = model;
        currentWorkflow = preferences.makeEnumPreference(WORKFLOW, Workflow.DISK_READING);
        summaryPanel = new SummaryPanel(model);
        logPanel = new LogPanel(model);
        fluxPanel = new FluxPanel(model);
        imagePanel = new ImagePanel(model);
        visualiserPanel = new VisualiserPanel(model);
        configurationPanel = new ConfigurationPanel(model);
        filesystemPanel = new FilesystemPanel(model);
        formatEditorPanel = new FormatEditorPanel(model);

        URL iconUrl = ApplicationFrame.class.getResource("/icon.png");
        if (iconUrl != null)
            setIconImage(Toolkit.getDefaultToolkit().getImage(iconUrl));
        setTitle("FluxEngine");

        int leftPaneWidth = configurationPanel.getPreferredSize().width;
        UIForTabbedPane<JTabbedPane> leftPane =
                tabbedPane().add(tab("Configuration").add(scrollPane()
                        .withPrefWidth(leftPaneWidth)
                        .withMinSize(leftPaneWidth, 0)
                        .withMaxSize(leftPaneWidth, Integer.MAX_VALUE)
                        .withVerticalScrollBarPolicy(UI.Active.ALWAYS)
                        .add(of(configurationPanel))));

        centreTabs = tabbedPane().withMinSize(100, 0)
                .add(tab("Format").add(of(formatEditorPanel)))
                .add(tab("Image").add(of(imagePanel)))
                .add(tab("Log").add(of(logPanel)))
                .add(tab("Flux").add(of(fluxPanel)))
                .add(tab("Files").add(of(filesystemPanel))).get(JTabbedPane.class);

        /* Start on the image, and open the editor when the custom format is selected. */
        centreTabs.setSelectedComponent(imagePanel);
        Viewable.cast(model.getSelectedFormat()).onChange(
                From.ALL, change -> {
                    if (ImageViewModel.CUSTOM_FORMAT.equals(change
                            .currentValue()
                            .orElseThrowUnchecked()))
                        EDT_EXECUTOR.execute(() -> {
                            if (ImageViewModel.CUSTOM_FORMAT.equals(model
                                    .getSelectedFormat()
                                    .get()))
                                centreTabs.setSelectedComponent(formatEditorPanel);
                        });
                });

        UIForSplitPane<JSplitPane> topPane =
                splitPane(HORIZONTAL).peek(pane -> pane.setResizeWeight(1.0))
                        .add(TOP, of(centreTabs))
                        .add(
                                BOTTOM,
                                tabbedPane().withMinSize(100, 0)
                                        .add(tab("Visualiser").add(of(visualiserPanel))));

        UIForPanel<JPanel> controlPanel = panel("wrap 4, center, nogrid")
                .add("aligny center", label("I want to"))
                .add(
                        "aligny center",
                        comboBox(currentWorkflow, Workflow.values(), Workflow::getDisplayName))
                .add(label(":"))
                .add(
                        "aligny center",
                        panel("fill, ins 0")
                                .withSizeExactly(sizePts(CARD_WIDTH_PTS, CARD_HEIGHT_PTS))
                                .add(
                                        "align center",
                                        currentWorkflow,
                                        createControlPanelCard(model)))
                .add(
                        "aligny center",
                        button("Stop")
                                .isEnabledIf(model.getBusy())
                                .withForeground(Color.RED)
                                .onClick(model::onEmergencyStop));

        UIForTabbedPane<JTabbedPane> bottomPane =
                tabbedPane().add(tab("Summary").add(panel("fillx, wrap 1")
                        .add("growx, pushx, hmin 100pt", of(summaryPanel))
                        .add("growx", controlPanel)));

        UIForSplitPane<JSplitPane> outerSplit = splitPane(HORIZONTAL).peek(pane -> {
                    pane.setResizeWeight(0.0);
                    pane.setDividerSize(5);
                    pane.setContinuousLayout(true);
                    /* setDividerLocation(int) before the component is
                     * realized has no effect (the split pane has zero size
                     * so the location is clamped). Defer until after pack/
                     * setVisible so the ConfigurationPanel gets its intended
                     * width without needing a manual resize or sash touch.
                     * withPrefWidth scales via UI.scale, so the divider must
                     * be scaled the same way. */
                    EDT_EXECUTOR.execute(() -> pane.setDividerLocation(UI.scale(leftPaneWidth)));
                })
                .add(TOP, leftPane)
                .add(
                        BOTTOM,
                        splitPane(Axis.VERTICAL).peek(pane -> pane.setResizeWeight(1.0))
                                .add(TOP, topPane)
                                .add(BOTTOM, bottomPane));

        of(this).withOnCloseOperation(UI.OnWindowClose.DISPOSE).onClose(it -> {
                    model.onEmergencyStop();
                    dispose();
                    System.exit(0);
                }).peek(frame -> {
                    frame.setJMenuBar(ApplicationMenu.createMenu());
                })
                .add(outerSplit);
    }

    private static @NonNull ViewSupplier<Workflow> createControlPanelCard(
            ImageViewModel model)
    {
        /* Disabling a Swing container does not disable its children, so
         * every interactive control inside the cards is bound to this
         * property instead. */
        Val<Boolean> notBusy = model.getBusy().viewAs(Boolean.class, busy -> !busy);
        Val<Boolean> hasDisk =
                model.getDisk().viewAs(Boolean.class, disk -> disk.diskLayout != null);
        Val<Boolean> notBusyAndHasDisk = Viewable.of(notBusy, hasDisk, (a, b) -> a && b);

        return workflow -> switch (workflow)
        {
            case DISK_READING -> panel("center, nogrid, ins 0")
                    .add(button("Read disk").isEnabledIf(notBusy).onClick(model::onReadDisk))
                    .add(label(" → "))
                    .add(button("Re-read bad tracks")
                            .isEnabledIf(notBusyAndHasDisk)
                            .onClick(model::onRereadDisk))
                    .add(label(" → "))
                    .add(createSplitButton(
                            notBusyAndHasDisk,
                            SplitPanelAction
                                    .builder()
                                    .setLabel("Save disk image")
                                    .setOnClick(model::onSaveDiskImage)
                                    .build(),
                            SplitPanelAction
                                    .builder()
                                    .setLabel("Save disk flux")
                                    .setOnClick(model::onSaveDiskFlux)
                                    .build()));

            case DISK_WRITING -> panel("center, nogrid, ins 0")
                    .add(button("Load disk image")
                            .isEnabledIf(notBusy)
                            .onClick(model::onLoadDiskImage))
                    .add(label(" → "))
                    .add(createSplitButton(
                            notBusyAndHasDisk,
                            SplitPanelAction
                                    .builder()
                                    .setLabel("Write flux to disk")
                                    .setOnClick(model::onWriteDisk)
                                    .build(),
                            SplitPanelAction
                                    .builder()
                                    .setLabel("Save flux to file")
                                    .setOnClick(model::onSaveDiskFlux)
                                    .build()));

            case IMAGE_PROCESSING -> panel("center, nogrid, ins 0")
                    .add(button("Load disk image")
                            .isEnabledIf(notBusy)
                            .onClick(model::onLoadDiskImage))
                    .add(label(" → "))
                    .add(label("use the Files tab above"))
                    .add(label(" → "))
                    .add(button("Save disk image")
                            .isEnabledIf(notBusy)
                            .onClick(model::onSaveDiskImage));
        };
    }

    /* Activate the flux tab for each request while this frame is attached. */
    @Override
    public void addNotify()
    {
        super.addNotify();
        fluxViewSubscription = model
                .getFluxViewRequests()
                .observeOn(UiUtils.EDT)
                .subscribe(tracks -> centreTabs.setSelectedComponent(fluxPanel));
    }

    /* Stop listening when the window is disposed, allowing it to be collected. */
    @Override
    public void removeNotify()
    {
        if (fluxViewSubscription != null)
        {
            fluxViewSubscription.dispose();
            fluxViewSubscription = null;
        }
        super.removeNotify();
    }

    enum Workflow
    {
        DISK_READING("read a disk"),
        DISK_WRITING("write a disk"),
        IMAGE_PROCESSING("access a disk image");

        private final String displayName;

        Workflow(String displayName)
        {
            this.displayName = displayName;
        }

        public String getDisplayName()
        {
            return displayName;
        }
    }
}
