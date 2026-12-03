package com.cowlark.fluxengine.gui;

import static java.lang.Math.round;
import static java.util.Objects.requireNonNull;
import static swingtree.UIFactoryMethods.menuItem;
import static swingtree.UIFactoryMethods.popupMenu;
import static swingtree.UIFactoryMethods.splitButton;

import com.cowlark.fluxengine.core.Bytes;
import io.reactivex.rxjava3.core.Scheduler;
import io.reactivex.rxjava3.schedulers.Schedulers;
import lombok.Builder;
import org.apache.commons.io.function.IORunnable;
import org.apache.commons.io.function.IOSupplier;
import sprouts.Tuple;
import sprouts.Val;
import sprouts.Var;
import sprouts.Viewable;
import swingtree.ComponentDelegate;
import swingtree.UIForAnySwing;
import swingtree.layout.Size;

import javax.imageio.ImageIO;
import javax.swing.Action;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

public class UiUtils
{
    public static final Executor EDT_EXECUTOR = cb -> {
        if (SwingUtilities.isEventDispatchThread())
            cb.run();
        else
            SwingUtilities.invokeLater(cb);
    };

    public static final Scheduler EDT = Schedulers.from(EDT_EXECUTOR);

    static final float PIXELS_PER_POINT = 96f / 72f;
    static final Color HEADER_COLOUR = new Color(0x00b4d8);
    static final Color DATA_OK_COLOUR = new Color(0x2ecc71);
    static final Color DATA_BAD_COLOUR = new Color(0xe74c3c);
    static final Color INDEX_LINE_COLOUR = new Color(0xf39c12);
    static final Color NO_DATA_COLOUR = new Color(0x5c5c5c);
    static final Color DATA_BUT_NO_FLUX_COLOUR = DATA_OK_COLOUR.darker();
    private static final Map<String, Icon> TINTED_ICONS = new ConcurrentHashMap<>();

    /* Combine boolean properties into views which track changes to their inputs. */
    public static Val<Boolean> and(Val<Boolean> v1, Val<Boolean> v2)
    {
        return Viewable.of(v1, v2, (b1, b2) -> b1 && b2);
    }

    public static Val<Boolean> or(Val<Boolean> v1, Val<Boolean> v2)
    {
        return Viewable.of(v1, v2, (b1, b2) -> b1 || b2);
    }

    public static Val<Boolean> not(Val<Boolean> v1)
    {
        return v1.viewAs(Boolean.class, b -> !b);
    }

    /* Fires the given action with the clicked component as its source, so that
     * actions which resolve their target from the event source work correctly.
     */
    static void fireAction(Action action, java.awt.Component source)
    {
        action.actionPerformed(new ActionEvent(
                source,
                ActionEvent.ACTION_PERFORMED,
                (String) action.getValue(Action.ACTION_COMMAND_KEY)));
    }

    public static Graphics2D getGraphics2D(Graphics g)
    {
        Graphics2D g2 = (Graphics2D) g;
        g2.setRenderingHint(
                RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        return g2;
    }

    public static int pointsToPixels(float widthPt)
    {
        return round(widthPt * PIXELS_PER_POINT);
    }

    public static Dimension dimensionPts(float widthPt, float heightPt)
    {
        return new Dimension(pointsToPixels(widthPt), pointsToPixels(heightPt));
    }

    public static Size sizePts(float widthPt, float heightPt)
    {
        return Size.of(pointsToPixels(widthPt), pointsToPixels(heightPt));
    }

    public static UIForAnySwing<?, ?> createSplitButton(
            Val<Boolean> isEnabled,
            SplitPanelAction... actions)
    {
        Var<SplitPanelAction> selectedItem = Var.of(actions[0]);

        JPopupMenu popupMenu = popupMenu().addAll(
                Tuple.of(SplitPanelAction.class, actions),
                action -> menuItem(action.label()).onClick(it1 -> {
                    selectedItem.set(action);
                    action.onClick().accept(null);
                })).get(JPopupMenu.class);

        return splitButton(actions[0].label())
                .isEnabledIf(isEnabled)
                .peek(b -> b.setPopupMenu(popupMenu))
                .withText(selectedItem.viewAs(String.class, SplitPanelAction::label))
                .onClick(it -> selectedItem
                        .get()
                        .onClick()
                        .accept(new ComponentDelegate<>(it.getComponent(), it.getEvent())))
                .peek(b -> {
                    /* Pin the button's preferred width to fit the longest
                     * label it can ever show, so that picking another action
                     * from the menu does not resize it and shift the layout. */
                    FontMetrics metrics = b.getFontMetrics(b.getFont());
                    int maxLabelWidth = Arrays
                            .stream(actions)
                            .map(action -> metrics.stringWidth(action.label()))
                            .max(Integer::compareTo)
                            .get();
                    Dimension preferred = b.getPreferredSize();
                    int borderPadding = preferred.width - metrics.stringWidth(actions[0].label());
                    b.setPreferredSize(new Dimension(
                            maxLabelWidth + borderPadding + b.getSplitWidth(),
                            preferred.height));
                });
    }

    /* Loads a bundled icon image. */
    static BufferedImage loadImage(String resource)
    {
        try
        {
            return requireNonNull(
                    ImageIO.read(UiUtils.class.getResource(resource)),
                    "missing icon resource " + resource);
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }

    /* Returns a version of the given black-and-white icon image whose dark
     * pixels take the foreground colour and whose light pixels take the
     * background colour, preserving antialiasing; cached per colour pair. */
    public static Icon createTintedIcon(BufferedImage image, String key, Color fg, Color bg)
    {
        return TINTED_ICONS.computeIfAbsent(
                key + "|" + fg.getRGB() + "|" + bg.getRGB(), ignored -> {
                    BufferedImage out = new BufferedImage(
                            image.getWidth(),
                            image.getHeight(),
                            BufferedImage.TYPE_INT_ARGB);
                    for (int y = 0; y < image.getHeight(); y++)
                        for (int x = 0; x < image.getWidth(); x++)
                        {
                            int argb = image.getRGB(x, y);
                            int alpha = (argb >>> 24) & 0xff;
                            int red = (argb >> 16) & 0xff;
                            int green = (argb >> 8) & 0xff;
                            int blue = argb & 0xff;

                            /* Brightness of the source pixel: 0 means black,
                             * 1 means white. */
                            double brightness = (red + green + blue) / (3.0 * 255);
                            out.setRGB(
                                    x,
                                    y,
                                    (alpha << 24) | ((int) (fg.getRed() +
                                            (bg.getRed() - fg.getRed()) * brightness) << 16) |
                                            ((int) (fg.getGreen() +
                                                    (bg.getGreen() - fg.getGreen()) * brightness) <<
                                                    8) | (int) (fg.getBlue() +
                                            (bg.getBlue() - fg.getBlue()) * brightness));
                        }
                    return new ImageIcon(out);
                });
    }

    public static Runnable wrapIOException(IORunnable callback)
    {
        return () -> {
            try
            {
                callback.run();
            }
            catch (IOException e)
            {
                throw new UncheckedIOException(e);
            }
        };
    }

    public static <T> Supplier<T> wrapIOException(IOSupplier<T> callback)
    {
        return () -> {
            try
            {
                return callback.get();
            }
            catch (IOException e)
            {
                throw new UncheckedIOException(e);
            }
        };
    }

    public static Function<Throwable, Void> reportError(String title)
    {
        return message -> {
            while (message instanceof CompletionException ||
                    message instanceof UncheckedIOException)
                message = message.getCause();
            if (!(message instanceof CancellationException))
            {
                String text = message.getMessage();
                EDT_EXECUTOR.execute(() -> JOptionPane.showMessageDialog(
                        null,
                        text,
                        title,
                        JOptionPane.ERROR_MESSAGE));
            }
            return null;
        };
    }

    /* Prompts for a save location and returns a destination for bytes to write on the EDT.
     * Cancelling the dialog or declining an overwrite cancels the future. */
    static CompletableFuture<Bytes> promptAndSave(
            Component parent,
            PreferencesReaderWriter preferences,
            String dialogTitle,
            String defaultFileName)
    {
        CompletableFuture<Bytes> result = new CompletableFuture<>();
        JFileChooser chooser = preferences.createFileChooser();
        chooser.setDialogTitle(dialogTitle);
        chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), defaultFileName));

        int choice = chooser.showSaveDialog(parent);
        if (choice != JFileChooser.APPROVE_OPTION)
        {
            result.cancel(false);
            return result;
        }

        File file = chooser.getSelectedFile();
        if (file.exists())
        {
            int overwrite = JOptionPane.showConfirmDialog(
                    parent,
                    file.getName() + " already exists. Overwrite it?",
                    "Confirm Overwrite",
                    JOptionPane.YES_NO_OPTION);
            if (overwrite != JOptionPane.YES_OPTION)
            {
                result.cancel(false);
                return result;
            }
        }

        result
                .thenAcceptAsync(data -> data.writeToFile(file.toPath()), EDT_EXECUTOR)
                .exceptionallyAsync(reportError("Could not save file"), EDT_EXECUTOR);

        return result;
    }

    public static String buildSanitisedString(byte[] source)
    {
        StringBuilder sb = new StringBuilder();
        boolean lastWasCR = false;
        for (int i = 0; i < source.length; i++)
        {
            int c = source[i] & 0xff;
            if ((c == '\n') && lastWasCR)
            {
                lastWasCR = false;
                continue;
            }

            if ((c == '\n') || (c == '\t') || ((c >= 32) && (c <= 126)))
                sb.append((char) c);
            else if (c == '\r')
                sb.append('\n');
            else
                sb.append(String.format("\\x%02x", c));

            lastWasCR = (c == '\r');
        }

        return sb.toString();
    }

    /* Blend semantic highlights into the current theme's background rather than a fixed grey. */
    static Color blend(Color background, Color highlight, double factor)
    {
        return new Color(
                interpolate(background.getRed(), highlight.getRed(), factor),
                interpolate(background.getGreen(), highlight.getGreen(), factor),
                interpolate(background.getBlue(), highlight.getBlue(), factor));
    }

    private static int interpolate(int low, int high, double factor)
    {
        return (int) (low + (high - low) * factor);
    }

    @Builder(setterPrefix = "set")
    record SplitPanelAction(String label, Val<Boolean> isEnabled,
                            Consumer<ComponentDelegate<JButton, ActionEvent>> onClick)
    {
    }
}
