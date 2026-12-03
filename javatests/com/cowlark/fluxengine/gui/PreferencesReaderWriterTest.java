package com.cowlark.fluxengine.gui;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cowlark.fluxengine.gui.ApplicationFrame.Workflow;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.Mockito;
import org.mockito.junit.MockitoJUnitRunner;
import sprouts.Association;
import sprouts.From;
import sprouts.Var;

import javax.swing.JFileChooser;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.prefs.Preferences;

@RunWith(MockitoJUnitRunner.class)
public class PreferencesReaderWriterTest
{
    @Rule public TemporaryFolder temporaryFolder = new TemporaryFolder();
    @Mock private Preferences preferences;
    private PreferencesReaderWriter writer = null;

    private static Association<String, String> assoc(String... pairs)
    {
        Association<String, String> result = Association.betweenLinked(String.class, String.class);
        for (int i = 0; i < pairs.length; i += 2)
            result = result.put(pairs[i], pairs[i + 1]);
        return result;
    }

    @Test
    public void fileChooserRestoresLastDirectory()
    {
        File directory = new File("saved-directory").getAbsoluteFile();
        when(preferences.get("current_directory", "")).thenReturn(directory.getPath());
        writer = new PreferencesReaderWriter(preferences);
        try (MockedConstruction<JFileChooser> choosers =
                Mockito.mockConstruction(JFileChooser.class))
        {
            JFileChooser chooser = writer.createFileChooser();
            verify(chooser).setCurrentDirectory(directory);
        }
    }

    @Test
    public void fileChooserNavigationIsRememberedEvenWhenCancelled()
    {
        File directory = new File("last-directory").getAbsoluteFile();
        when(preferences.get("current_directory", "")).thenReturn("");
        writer = new PreferencesReaderWriter(preferences);
        try (MockedConstruction<JFileChooser> choosers =
                Mockito.mockConstruction(JFileChooser.class))
        {
            JFileChooser chooser = writer.createFileChooser();
            ArgumentCaptor<PropertyChangeListener> listener =
                    ArgumentCaptor.forClass(PropertyChangeListener.class);
            verify(chooser).addPropertyChangeListener(
                    Mockito.eq(JFileChooser.DIRECTORY_CHANGED_PROPERTY),
                    listener.capture());
            listener
                    .getValue()
                    .propertyChange(new PropertyChangeEvent(
                            chooser,
                            JFileChooser.DIRECTORY_CHANGED_PROPERTY,
                            null,
                            directory));
            when(chooser.showOpenDialog(null)).thenReturn(JFileChooser.CANCEL_OPTION);
            assertThat(chooser.showOpenDialog(null)).isEqualTo(JFileChooser.CANCEL_OPTION);
            verify(preferences).put("current_directory", directory.getPath());

            when(preferences.get("current_directory", "")).thenReturn(directory.getPath());
            JFileChooser next = new PreferencesReaderWriter(preferences).createFileChooser();
            verify(next).setCurrentDirectory(directory);
        }
    }

    @Test
    public void fileChooserKeepsSystemDefaultWhenNoDirectoryIsSaved()
    {
        when(preferences.get("current_directory", "")).thenReturn("");
        writer = new PreferencesReaderWriter(preferences);
        try (MockedConstruction<JFileChooser> choosers =
                Mockito.mockConstruction(JFileChooser.class))
        {
            JFileChooser chooser = writer.createFileChooser();
            verify(chooser, Mockito.never()).setCurrentDirectory(Mockito.any());
        }
    }

    @Test
    public void workflowPreferenceRestoresSavedSelection()
    {
        when(preferences.get("workflow", "DISK_READING")).thenReturn("IMAGE_PROCESSING");
        writer = new PreferencesReaderWriter(preferences);

        assertThat(writer.makeEnumPreference("workflow", Workflow.DISK_READING).get()).isEqualTo(
                Workflow.IMAGE_PROCESSING);
    }

    @Test
    public void workflowPreferenceUsesDefaultWhenMissing()
    {
        when(preferences.get("workflow", "DISK_READING")).thenReturn("DISK_READING");
        writer = new PreferencesReaderWriter(preferences);

        assertThat(writer.makeEnumPreference("workflow", Workflow.DISK_READING).get()).isEqualTo(
                Workflow.DISK_READING);
    }

    @Test
    public void workflowPreferenceUsesDefaultForUnknownValue()
    {
        when(preferences.get("workflow", "DISK_READING")).thenReturn("OLD_WORKFLOW");
        writer = new PreferencesReaderWriter(preferences);

        assertThat(writer.makeEnumPreference("workflow", Workflow.DISK_READING).get()).isEqualTo(
                Workflow.DISK_READING);
    }

    @Test
    public void workflowPreferencePersistsSelectionChanges()
    {
        when(preferences.get("workflow", "DISK_READING")).thenReturn("DISK_READING");
        writer = new PreferencesReaderWriter(preferences);
        Var<Workflow> workflow = writer.makeEnumPreference("workflow", Workflow.DISK_READING);

        workflow.set(From.VIEW, Workflow.DISK_WRITING);

        verify(preferences).put("workflow", "DISK_WRITING");
    }

    @Test
    public void setOptionsForFormatEncodesIntoPreferences()
    {
        writer = new PreferencesReaderWriter(preferences);

        writer.setOptionsForFormat("ibm", assoc("tracks", "c0-80", "side", "0"));

        verify(preferences).put("format_ibm", "tracks=c0-80&side=0");
    }

    @Test
    public void getOptionsForFormatDecodesFromPreferences()
    {
        when(preferences.get("format_ibm", "")).thenReturn("tracks=c0-80&side=0");
        writer = new PreferencesReaderWriter(preferences);

        assertThat(writer.getOptionsForFormat("ibm").toMap()).isEqualTo(assoc(
                "tracks",
                "c0-80",
                "side",
                "0").toMap());
    }

    @Test
    public void roundTripPreservesOptions()
    {
        writer = new PreferencesReaderWriter(preferences);
        Association<String, String> options =
                assoc("density", "hd", "cylinders", "0-79", "rotational-period-ms", "200");

        writer.setOptionsForFormat("ibm", options);

        when(preferences.get("format_ibm", "")).thenReturn(
                "density=hd&cylinders=0-79&rotational-period-ms=200");
        assertThat(writer.getOptionsForFormat("ibm").toMap()).isEqualTo(options.toMap());
    }

    @Test
    public void roundTripEncodesSpecialCharacters()
    {
        writer = new PreferencesReaderWriter(preferences);
        Association<String, String> options =
                assoc("comment", "hello world & goodbye", "path", "a=b%c+d");

        writer.setOptionsForFormat("amiga", options);

        String stored = options
                .entrySet()
                .stream()
                .map(entry -> java.net.URLEncoder.encode(
                        entry.first(),
                        java.nio.charset.StandardCharsets.UTF_8) + "=" + java.net.URLEncoder.encode(
                        entry.second(),
                        java.nio.charset.StandardCharsets.UTF_8))
                .collect(java.util.stream.Collectors.joining("&"));
        when(preferences.get("format_amiga", "")).thenReturn(stored);

        assertThat(writer.getOptionsForFormat("amiga").toMap()).isEqualTo(options.toMap());
    }

    @Test
    public void getOptionsForFormatReturnsEmptyMapWhenNotSet()
    {
        when(preferences.get("format_unknown", "")).thenReturn("");
        writer = new PreferencesReaderWriter(preferences);

        assertThat(writer.getOptionsForFormat("unknown")).isEmpty();
    }

    @Test
    public void setStringPreferenceStoresValue()
    {
        writer = new PreferencesReaderWriter(preferences);

        writer.setStringPreference("last-format", "ibm");

        verify(preferences).put("last-format", "ibm");
    }

    @Test
    public void getStringPreferenceReturnsDefaultWhenNotSet()
    {
        when(preferences.get("missing", "default")).thenReturn("default");
        writer = new PreferencesReaderWriter(preferences);

        assertThat(writer.getStringPreference("missing", "default")).isEqualTo("default");
    }

    /* File-backed values preserve large Unicode source text across reader instances. */
    @Test
    public void filePreferenceRoundTripsLargeText() throws Exception
    {
        Path directory = temporaryFolder.getRoot().toPath().resolve("config");
        writer = new PreferencesReaderWriter(preferences, directory);
        String text = "# A comment with Unicode: ä\n".repeat(1000);

        writer.setStringPreference(PreferencesReaderWriter.CUSTOM_FORMAT_TEXT, text);

        assertThat(Files.readString(directory.resolve("custom_format_text.dat"))).isEqualTo(text);
        PreferencesReaderWriter restored = new PreferencesReaderWriter(preferences, directory);
        assertThat(restored.getStringPreference(
                PreferencesReaderWriter.CUSTOM_FORMAT_TEXT,
                "")).isEqualTo(text);
        Mockito.verifyNoInteractions(preferences);
    }

    /* Missing files use defaults, while saving an empty value replaces existing content. */
    @Test
    public void filePreferenceSupportsDefaultsAndEmptyValues()
    {
        writer = new PreferencesReaderWriter(preferences, temporaryFolder.getRoot().toPath());
        String name = PreferencesReaderWriter.CUSTOM_FORMAT_TEXT;
        assertThat(writer.getStringPreference(name, "default")).isEqualTo("default");

        writer.setStringPreference(name, "previous contents");
        writer.setStringPreference(name, "");

        assertThat(writer.getStringPreference(name, "default")).isEmpty();
        Mockito.verifyNoInteractions(preferences);
    }
}
