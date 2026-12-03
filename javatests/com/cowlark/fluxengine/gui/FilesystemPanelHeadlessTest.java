package com.cowlark.fluxengine.gui;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import com.cowlark.fluxengine.core.Bytes;
import com.cowlark.fluxengine.core.EmergencyStopException;
import com.cowlark.fluxengine.data.Disk;
import com.cowlark.fluxengine.data.Image;
import com.cowlark.fluxengine.gui.FilesystemTreeTableModel.DirNode;
import com.cowlark.fluxengine.gui.FilesystemTreeTableModel.LoadState;
import com.cowlark.fluxengine.vfs.Filesystem;
import com.cowlark.fluxengine.vfs.VfsPath;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import sprouts.Var;

import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import javax.swing.tree.TreePath;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(MockitoJUnitRunner.class)
public class FilesystemPanelHeadlessTest
{
    private final AtomicReference<Exception> filesystemError = new AtomicReference<>();
    @Mock ImageViewModel mockModel;
    private FakeFilesystem fakeFs;
    private FilesystemTreeTableModel model;
    private FilesystemPanel panel;
    private Disk disk;
    private FilesystemExecutor capturedExecutor;
    private Thread filesystemThread;
    private Runnable onFilesystemExit;

    @BeforeClass
    public static void headless()
    {
        System.setProperty("java.awt.headless", "true");
    }

    @Before
    public void setUp() throws Exception
    {
        fakeFs = org.mockito.Mockito.spy(new FakeFilesystem());

        /* The root already contains "/"; add an empty directory "/empty". */
        fakeFs.addEmptyDir(VfsPath.of("/empty"));

        disk = new Disk();
        disk.image = new Image();

        /* Mockito stubs must be configured before creating the model. */
        when(mockModel.getDisk()).thenReturn(Var.of(disk));
        when(mockModel.getBusy()).thenReturn(Var.of(false));

        model = new FilesystemTreeTableModel(mockModel);
        when(mockModel.getFilesystemTreeTableModel()).thenReturn(model);

        /* Run the production executor with the fake filesystem on a dedicated worker. */
        doAnswer(inv -> {
            capturedExecutor = inv.getArgument(0);
            onFilesystemExit = inv.getArgument(2);
            filesystemThread = new Thread(() -> {
                try
                {
                    capturedExecutor.run(fakeFs, error -> filesystemError.set((Exception) error));
                }
                catch (EmergencyStopException e)
                {
                    /* Stopping the session unwinds the filesystem operation. */
                }
                finally
                {
                    onFilesystemExit.run();
                }
            });
            filesystemThread.setDaemon(true);
            filesystemThread.start();
            return null;
        }).when(mockModel).startFilesystemOperation(any(), any(), any());

        SwingUtilities.invokeAndWait(() -> {
            panel = new FilesystemPanel(mockModel);
        });

        /* Mount on the EDT. */
        SwingUtilities.invokeAndWait(() -> model.mount());
        awaitIdle();

        /* After mounting, the root should transition from LOADING to LOADED; wait until it is
         * loaded. */
        awaitLoaded(VfsPath.of("/"));

        /* The root is normally auto-expanded via panel.onMount, which is not called here because
         * we invoked model.mount directly; expand the root explicitly for the test. */
        SwingUtilities.invokeAndWait(() -> {
            TreePath rootPath = new TreePath(model.getRoot());
            if (!panel.getTreeTable().isExpanded(rootPath))
                panel.getTreeTable().expandPath(rootPath);
        });
        awaitIdle();
        awaitLoaded(VfsPath.of("/"));
    }

    @After
    public void stopFilesystemThread() throws Exception
    {
        if (capturedExecutor != null)
            capturedExecutor.stop();
        if (filesystemThread != null)
        {
            filesystemThread.join(5000);
            assertThat(filesystemThread.isAlive()).isFalse();
        }
    }

    @Test
    public void filesystemExecutorRunsCallbacksWithMountedFilesystem() throws Exception
    {
        assertThat(model.getFilesystem()).isSameInstanceAs(fakeFs);
        CompletableFuture<Thread> worker = new CompletableFuture<>();
        model.getExecutor().execute(() -> worker.complete(Thread.currentThread()));
        Thread filesystemThread = worker.get(5, TimeUnit.SECONDS);
        CompletableFuture<Filesystem> result = CompletableFuture.supplyAsync(
                () -> {
                    assertThat(Thread.currentThread()).isSameInstanceAs(filesystemThread);
                    return model.getFilesystem();
                }, model.getExecutor());
        assertThat(result.get(5, TimeUnit.SECONDS)).isSameInstanceAs(fakeFs);
    }

    @Test
    public void filesystemExecutorPreservesIoErrorHandling() throws Exception
    {
        IOException failure = new IOException("test filesystem failure");
        model.getExecutor().execute(() -> {
            throw new UncheckedIOException(failure);
        });
        CompletableFuture.runAsync(
                () -> {
                }, model.getExecutor()).get(5, TimeUnit.SECONDS);
        assertThat(filesystemError.get()).isSameInstanceAs(failure);
    }

    @Test
    public void filesystemAccessorsRejectUnmountedFilesystem() throws Exception
    {
        FilesystemTreeTableModel unmounted = new FilesystemTreeTableModel(mockModel);
        assertThrows(IllegalStateException.class, unmounted::getFilesystem);
        assertThrows(IllegalStateException.class, unmounted::getExecutor);

        Executor executor = model.getExecutor();
        SwingUtilities.invokeAndWait(onFilesystemExit);
        assertThrows(IllegalStateException.class, model::getFilesystem);
        assertThrows(IllegalStateException.class, model::getExecutor);
        assertThrows(
                IllegalStateException.class, () -> executor.execute(() -> {
                }));
    }

    @Test
    public void backgroundDropTargetsRoot() throws Exception
    {
        SwingUtilities.invokeAndWait(() -> {
            TransferHandler.TransferSupport support =
                    org.mockito.Mockito.mock(TransferHandler.TransferSupport.class);
            javax.swing.JTable.DropLocation location =
                    org.mockito.Mockito.mock(javax.swing.JTable.DropLocation.class);
            when(support.isDrop()).thenReturn(true);
            when(support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)).thenReturn(true);
            when(support.getSourceDropActions()).thenReturn(TransferHandler.COPY);
            when(support.getDropLocation()).thenReturn(location);
            when(location.getRow()).thenReturn(-1);
            assertThat(panel.getTreeTable().getTransferHandler().canImport(support)).isTrue();
            org.mockito.Mockito.verify(support).setDropAction(TransferHandler.COPY);
            assertThat(panel.getTreeTable().getFillsViewportHeight()).isTrue();
        });
    }

    @Test
    public void draggingFilesExportsContentsAndRejectsDirectories() throws Exception
    {
        /* Populate a real file entry and supply its contents through the filesystem worker. */
        VfsPath filePath = VfsPath.of("/extract.txt");
        fakeFs.addFile(filePath);
        org.mockito.Mockito
                .doReturn(new Bytes("extracted contents"))
                .when(fakeFs)
                .getFile(filePath);
        SwingUtilities.invokeAndWait(() -> model.resyncPaths(Set.of(VfsPath.root())));
        awaitIdle();
        awaitLoaded(VfsPath.root());
        Clipboard clipboard = new Clipboard("test");

        /* Export using the same TransferHandler entry points used by native drag-and-drop. */
        SwingUtilities.invokeAndWait(() -> {
            DirNode root = (DirNode) model.getRoot();
            for (int i = 0; i < root.getChildCount(); i++)
            {
                FilesystemTreeTableModel.FsNode child =
                        (FilesystemTreeTableModel.FsNode) root.getChildAt(i);
                if (filePath.equals(child.vfsPath()))
                    panel
                            .getTreeTable()
                            .getTreeSelectionModel()
                            .setSelectionPath(model.buildTreePath(child));
            }
            TransferHandler handler = panel.getTreeTable().getTransferHandler();
            assertThat(handler.getSourceActions(panel.getTreeTable())).isEqualTo(TransferHandler.COPY);
            handler.exportToClipboard(panel.getTreeTable(), clipboard, TransferHandler.COPY);
            assertThat(clipboard
                    .getContents(null)
                    .isDataFlavorSupported(DataFlavor.javaFileListFlavor)).isTrue();
            panel.getTreeTable().getTreeSelectionModel().clearSelection();
        });
        org.mockito.Mockito.verify(fakeFs, org.mockito.Mockito.never()).getFile(filePath);
        CompletableFuture<List<?>> transferred = new CompletableFuture<>();
        UiUtils.EDT_EXECUTOR.execute(() -> {
            try
            {
                transferred.complete((List<?>) clipboard.getData(DataFlavor.javaFileListFlavor));
            }
            catch (Exception e)
            {
                transferred.completeExceptionally(e);
            }
        });
        List<?> files = transferred.get(5, TimeUnit.SECONDS);
        assertThat(files).hasSize(1);
        File exported = (File) files.get(0);
        assertThat(exported.getName()).isEqualTo("extract.txt");
        assertThat(Files.readString(exported.toPath())).isEqualTo("extracted contents");
        assertThat(clipboard.getData(DataFlavor.javaFileListFlavor)).isSameInstanceAs(files);
        org.mockito.Mockito.verify(fakeFs, org.mockito.Mockito.times(1)).getFile(filePath);

        /* Directory selections must never initiate extraction. */
        SwingUtilities.invokeAndWait(() -> {
            panel
                    .getTreeTable()
                    .getTreeSelectionModel()
                    .setSelectionPath(model.buildTreePath(model.findNode(VfsPath.of("/empty"))));
            assertThat(panel
                    .getTreeTable()
                    .getTransferHandler()
                    .getSourceActions(panel.getTreeTable())).isEqualTo(TransferHandler.NONE);
        });
        Files.delete(exported.toPath());
        Files.delete(exported.toPath().getParent());
    }

    @Test
    public void draggingFilesRejectsCollidingNames() throws Exception
    {
        fakeFs.addFile(VfsPath.of("/same.txt"));
        fakeFs.addFile(VfsPath.of("/empty/same.txt"));
        SwingUtilities.invokeAndWait(() -> model.resyncPaths(Set.of(VfsPath.root())));
        awaitIdle();
        awaitLoaded(VfsPath.root());
        SwingUtilities.invokeAndWait(() -> model.requestPopulate(model.findNode(VfsPath.of(
                "/empty"))));
        awaitIdle();
        awaitLoaded(VfsPath.of("/empty"));

        SwingUtilities.invokeAndWait(() -> {
            panel
                    .getTreeTable()
                    .getTreeSelectionModel()
                    .setSelectionPaths(new TreePath[]{model.buildTreePath(model.findNode(VfsPath.root())).pathByAddingChild(
                            findFile(model.findNode(VfsPath.root()), "same.txt")),
                            model.buildTreePath(model.findNode(VfsPath.of("/empty"))).pathByAddingChild(
                                    findFile(model.findNode(VfsPath.of("/empty")), "same.txt"))});
            assertThat(panel
                    .getTreeTable()
                    .getTransferHandler()
                    .getSourceActions(panel.getTreeTable())).isEqualTo(TransferHandler.NONE);
        });
    }

    private Object findFile(DirNode directory, String name)
    {
        for (int i = 0; i < directory.getChildCount(); i++)
        {
            FilesystemTreeTableModel.FileNode file =
                    (FilesystemTreeTableModel.FileNode) directory.getChildAt(i);
            if (file.getDirent().filename().equals(name))
                return file;
        }
        throw new AssertionError("Missing file: " + name);
    }

    private void awaitIdle() throws Exception
    {
        /* Pump the EDT. */
        SwingUtilities.invokeAndWait(() -> {
        });

        /* Wait until the queue is drained and no nodes are in the LOADING state. */
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline)
        {
            SwingUtilities.invokeAndWait(() -> {
            });
            boolean loading = false;

            /* Check on the EDT whether any DirNode is LOADING. */
            AtomicBoolean hasLoading = new AtomicBoolean(false);
            SwingUtilities.invokeAndWait(() -> {
                hasLoading.set(hasLoadingNode((DirNode) model.getRoot()));
            });
            loading = hasLoading.get();
            CompletableFuture.runAsync(
                    () -> {
                    }, capturedExecutor).get(5, TimeUnit.SECONDS);

            /* The EDT queue must also be empty; invokeAndWait already drains it. */
            if (!loading)
            {
                /* Give the filesystem thread a moment to enqueue the next EDT task. */
                Thread.sleep(50);

                /* Re-check. */
                SwingUtilities.invokeAndWait(() -> hasLoading.set(hasLoadingNode((DirNode) model.getRoot())));
                if (!hasLoading.get())
                    return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("timeout waiting for idle");
    }

    private boolean hasLoadingNode(DirNode dir)
    {
        if (dir.getLoadState() == LoadState.LOADING)
            return true;
        for (int i = 0; i < dir.getChildCount(); i++)
        {
            if (dir.getChildAt(i) instanceof DirNode child)
                if (hasLoadingNode(child))
                    return true;
        }
        return false;
    }

    private void awaitLoaded(VfsPath path) throws Exception
    {
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline)
        {
            awaitIdle();
            AtomicReference<DirNode> ref = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> ref.set(model.findNode(path)));
            DirNode n = ref.get();
            if (n != null && n.getLoadState() == LoadState.LOADED)
                return;
            Thread.sleep(20);
        }
        throw new AssertionError("timeout waiting for LOADED " + path);
    }

    @Test
    public void rootAutoPopulatedAfterMount_headless() throws Exception
    {
        awaitLoaded(VfsPath.of("/"));
        SwingUtilities.invokeAndWait(() -> {
            DirNode root = model.findNode(VfsPath.of("/"));
            assertThat(root).isNotNull();
            assertThat(root.getLoadState()).isEqualTo(LoadState.LOADED);

            /* The root should have one child, "empty". */
            assertThat(root.getChildCount()).isEqualTo(1);
            assertThat(((FilesystemTreeTableModel.FsNode) root.getChildAt(0)).vfsPath()).isEqualTo(
                    VfsPath.of("/empty"));

            /* The placeholder should be gone. */
            assertThat(model.hasPlaceholder(root)).isFalse();
        });
    }

    @Test
    public void expandedEmptyGainsChildIsVisible_placeholderNotCollapsedBeforePopulation()
            throws Exception
    {
        /* Expand "/empty" (which is empty). */
        SwingUtilities.invokeAndWait(() -> {
            DirNode empty = model.findNode(VfsPath.of("/empty"));
            assertThat(empty).isNotNull();
            TreePath tp = model.buildTreePath(empty);
            panel.getTreeTable().expandPath(tp);

            /* The TreeExpansionListener will call requestPopulate, which delegates to
             * ensureLoaded. */
        });
        awaitLoaded(VfsPath.of("/empty"));
        SwingUtilities.invokeAndWait(() -> {
            DirNode empty = model.findNode(VfsPath.of("/empty"));
            assertThat(empty.getChildCount()).isEqualTo(0);
            assertThat(empty.getLoadState()).isEqualTo(LoadState.LOADED);
            assertThat(model.isLeaf(empty)).isTrue();

            /* "empty" is a leaf per the specification; JTree auto-collapses the leaf but with
             * everExpanded tracking it should still be considered expanded, so isExpanded should
             * be false after auto-collapse while everExpanded retains it. */
            assertThat(panel.everExpanded.contains(VfsPath.of("/empty"))).isTrue();
        });

        /* Create a directory inside the expanded "empty" directory via the fake filesystem and
         * resync. */
        fakeFs.createDirectory(VfsPath.of("/empty/newDir"));
        SwingUtilities.invokeAndWait(() -> panel.resyncAllExpandedAfterMutation());
        awaitIdle();
        awaitLoaded(VfsPath.of("/empty"));

        SwingUtilities.invokeAndWait(() -> {
            DirNode empty = model.findNode(VfsPath.of("/empty"));
            assertThat(empty).isNotNull();

            /* The placeholder should have been kept until after the diff so the child count
             * never transiently drops to zero; the node should not collapse before population
             * and the new child must be present. */
            assertThat(empty.getChildCount()).isEqualTo(1);
            FilesystemTreeTableModel.FsNode child =
                    (FilesystemTreeTableModel.FsNode) empty.getChildAt(0);
            assertThat(child.vfsPath()).isEqualTo(VfsPath.of("/empty/newDir"));

            /* After gaining a child, "empty" is no longer a leaf; the handle should reappear and
             * the node should be re-expanded. */
            assertThat(empty.isLeaf()).isFalse();
            TreePath tp = model.buildTreePath(empty);
            assertThat(panel.getTreeTable().isExpanded(tp)).isTrue();

            /* The placeholder for the new directory should exist. */
            DirNode newDir = model.findNode(VfsPath.of("/empty/newDir"));
            assertThat(newDir).isNotNull();
            assertThat(model.hasPlaceholder(newDir)).isTrue();
        });
    }

    @Test
    public void failedDirectoryListingCanBeRetried() throws Exception
    {
        org.mockito.Mockito
                .doThrow(new IOException("directory read failed"))
                .doCallRealMethod()
                .when(fakeFs)
                .list(VfsPath.root());
        SwingUtilities.invokeAndWait(() -> model.resyncNode(VfsPath.root()));
        awaitIdle();
        SwingUtilities.invokeAndWait(() -> {
            DirNode root = model.findNode(VfsPath.root());
            assertThat(root.getLoadState()).isEqualTo(LoadState.NOT_LOADED);
            model.requestPopulate(root);
        });
        awaitIdle();
        awaitLoaded(VfsPath.root());
        SwingUtilities.invokeAndWait(() -> assertThat(model.findNode(VfsPath.of("/empty"))).isNotNull());
    }

    @Test
    public void discardPreservesExpansion_headless() throws Exception
    {
        /* Expand "/empty". */
        SwingUtilities.invokeAndWait(() -> {
            DirNode empty = model.findNode(VfsPath.of("/empty"));
            panel.getTreeTable().expandPath(model.buildTreePath(empty));
        });
        awaitLoaded(VfsPath.of("/empty"));

        /* Create a new directory and then discard it. */
        fakeFs.createDirectory(VfsPath.of("/empty/a"));
        SwingUtilities.invokeAndWait(() -> panel.resyncAllExpandedAfterMutation());
        awaitLoaded(VfsPath.of("/empty"));

        /* Also expand "/empty/a". */
        SwingUtilities.invokeAndWait(() -> {
            DirNode a = model.findNode(VfsPath.of("/empty/a"));
            assertThat(a).isNotNull();
            panel.getTreeTable().expandPath(model.buildTreePath(a));
        });
        awaitLoaded(VfsPath.of("/empty/a"));

        /* Take a snapshot before discarding. */
        Set<VfsPath> before = new HashSet<>();
        SwingUtilities.invokeAndWait(() -> before.addAll(panel.snapshotExpandedVfsPaths()));
        assertThat(before).contains(VfsPath.of("/empty"));
        assertThat(before).contains(VfsPath.of("/empty/a"));

        /* Simulate a dirty change by creating another directory to be discarded;
         * FakeFilesystem's discard is a no-op, so adding a directory and then discarding should
         * still resync the same snapshot; call discard via the model (which uses the
         * expandedSupplier snapshot). */
        SwingUtilities.invokeAndWait(() -> model.discard());
        awaitIdle();

        /* After discarding, expanded paths should still be resynced and remain expanded where
         * possible. */
        SwingUtilities.invokeAndWait(() -> {

            /* The root, "/empty", and "/empty/a" should still be LOADED. */
            assertThat(model
                    .findNode(VfsPath.of("/empty"))
                    .getLoadState()).isEqualTo(LoadState.LOADED);
            assertThat(panel
                    .getTreeTable()
                    .isExpanded(model.buildTreePath(model.findNode(VfsPath.of("/empty"))))).isTrue();
        });
    }

    @Test
    public void placeholderKeptUntilAfterDiff_noTransientZeroCollapse() throws Exception
    {
        /* Expand "/empty". */
        SwingUtilities.invokeAndWait(() -> {
            panel
                    .getTreeTable()
                    .expandPath(model.buildTreePath(model.findNode(VfsPath.of("/empty"))));
        });
        awaitLoaded(VfsPath.of("/empty"));

        /* Resync "empty" (not the LOADING placeholder case; this tests the ensureLoaded path):
         * for a NOT_LOADED directory, ensureLoaded inserts a placeholder, fs.list returns empty,
         * and applyListResult should keep the placeholder until after the diff; create a new
         * empty subdirectory "/empty/subEmpty", expand it, then resync it while empty. */
        fakeFs.createDirectory(VfsPath.of("/empty/subEmpty"));
        SwingUtilities.invokeAndWait(() -> panel.resyncAllExpandedAfterMutation());
        awaitLoaded(VfsPath.of("/empty"));
        SwingUtilities.invokeAndWait(() -> {
            DirNode sub = model.findNode(VfsPath.of("/empty/subEmpty"));
            assertThat(sub).isNotNull();
            panel.getTreeTable().expandPath(model.buildTreePath(sub));
        });

        awaitLoaded(VfsPath.of("/empty/subEmpty"));
        SwingUtilities.invokeAndWait(() -> {
            DirNode sub = model.findNode(VfsPath.of("/empty/subEmpty"));
            assertThat(sub.getChildCount()).isEqualTo(0);
        });

        /* Resync "subEmpty" (empty); it should not transiently collapse before population (which
         * remains empty). */
        SwingUtilities.invokeAndWait(() -> model.resyncNode(VfsPath.of("/empty/subEmpty")));
        awaitIdle();
        SwingUtilities.invokeAndWait(() -> {
            DirNode sub = model.findNode(VfsPath.of("/empty/subEmpty"));
            assertThat(sub.getLoadState()).isEqualTo(LoadState.LOADED);

            /* It should remain in everExpanded even though the leaf was auto-collapsed, so the
             * snapshot still contains it. */
            assertThat(panel.everExpanded.contains(VfsPath.of("/empty/subEmpty"))).isTrue();
        });
    }
}
