package com.cowlark.fluxengine.vfs;

import com.cowlark.fluxengine.config.ConfigProto;
import com.cowlark.fluxengine.core.Bytes;
import com.cowlark.fluxengine.core.Logger;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import lombok.Builder;
import org.apache.commons.lang3.function.FailableConsumer;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public abstract class Filesystem implements AutoCloseable
{
    private static final org.slf4j.Logger logger = LoggerFactory.getLogger(Filesystem.class);

    protected static Dirent ROOT_DIRENT = Dirent
            .builder()
            .setFilename("")
            .setPath(VfsPath.of("/"))
            .setFileType(FileType.IS_DIR)
            .setAttributes(ImmutableMap
                    .<String, String>builder()
                    .put(FileAttributes.FILENAME.name(), "")
                    .put(FileAttributes.FILE_TYPE.name(), "dir")
                    .build())
            .build();

    private final ImmutableSet<Capability> capabilities;

    protected Filesystem(ImmutableSet<Capability> capabilities)
    {
        this.capabilities = capabilities;
    }

    public static void doWithFilesystem(
            ConfigProto config,
            FailableConsumer<Filesystem, IOException> callback)
    {
        FilesystemOperation op = new FilesystemOperation()
        {
            @Override
            public void run(Filesystem filesystem) throws IOException
            {
                callback.accept(filesystem);
            }
        };

        op.setConfig(config);
        op.create().blockingSubscribe(
                Logger::log, e -> {
                    logger.atError().setCause(e).log("filesystem thread failed");
                });
    }

    private static void recursivelyAddToZipfile(
            Filesystem fs,
            ZipOutputStream zos,
            Path zpath,
            VfsPath path) throws IOException
    {
        Filesystem.Dirent dirent = fs.getDirent(path);
        switch (dirent.fileType())
        {
            case IS_FILE ->
            {
                ZipEntry entry = new ZipEntry(zpath.resolve(dirent.filename()).toString());
                zos.putNextEntry(entry);
                zos.write(fs.getFile(dirent.path()).toByteArray());
                zos.closeEntry();
            }

            case IS_DIR ->
            {
                Path childZpath = zpath.resolve(dirent.filename());
                for (Filesystem.Dirent childDirent : fs.list(dirent.path()).values())
                {
                    recursivelyAddToZipfile(fs, zos, childZpath, childDirent.path());
                }
            }
        }
    }

    @Override
    public void close() throws Exception
    {
    }

    /**
     * Retrieve capability information.
     */
    public ImmutableSet<Capability> getCapabilities()
    {
        return capabilities;
    }

    /**
     * Create a filesystem on the disk.
     */
    public void create(boolean quick, String volumeName) throws IOException
    {
        throw new UnsupportedOperationException();
    }

    /**
     * Are all sectors on the filesystem present and good? (Does not check
     * filesystem consistency.)
     */
    public void check()
    {
        throw new UnsupportedOperationException();
    }

    /**
     * Get volume metadata.
     */
    public ImmutableMap<String, String> getFilesystemMetadata() throws IOException
    {
        throw new UnsupportedOperationException();
    }

    /**
     * Update volume metadata.
     */
    public void putFilesystemMetadata(ImmutableMap<String, String> metadata) throws IOException
    {
        throw new UnsupportedOperationException();
    }

    /**
     * List files in a given directory.
     */
    public ImmutableMap<String, Dirent> list(VfsPath path) throws IOException
    {
        throw new UnsupportedOperationException();
    }

    /**
     * Read a file.
     */
    public Bytes getFile(VfsPath path) throws IOException
    {
        throw new UnsupportedOperationException();
    }

    /**
     * Read a file/directory recursively into a zipfile.
     */
    public Bytes getFiles(Filesystem fs, Iterable<VfsPath> paths) throws IOException
    {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos))
        {
            for (VfsPath path : paths)
                recursivelyAddToZipfile(fs, zos, Path.of(""), path);
        }
        return new Bytes(baos.toByteArray());
    }

    /**
     * Write a file.
     */
    public void putFile(VfsPath path, Bytes bytes) throws IOException
    {
        throw new UnsupportedOperationException();
    }

    /**
     * Get a single file dirent (which includes the metadata).
     */
    public Dirent getDirent(VfsPath path) throws IOException
    {
        throw new UnsupportedOperationException();
    }

    /**
     * Update file metadata.
     */
    public void putFileMetadata(VfsPath path, ImmutableMap<String, String> metadata)
    {
        throw new UnsupportedOperationException();
    }

    /**
     * Creates a directory.
     */
    public void createDirectory(VfsPath path) throws IOException
    {
        throw new UnsupportedOperationException();
    }

    /**
     * Deletes a file or empty directory.
     */
    public void deleteFile(VfsPath path) throws IOException
    {
        throw new UnsupportedOperationException();
    }

    /**
     * Deletes a file or directory and all contents.
     */
    public void deleteFileRecursively(VfsPath path) throws IOException
    {
        Filesystem.Dirent dirent = getDirent(path);
        switch (dirent.fileType())
        {
            case IS_FILE -> deleteFile(path);

            case IS_DIR ->
            {
                for (Filesystem.Dirent childDirent : list(dirent.path()).values())
                    deleteFileRecursively(childDirent.path());
                deleteFile(path);
            }
        }
    }

    /**
     * Moves a file (including renaming it).
     */
    public void moveFile(VfsPath oldName, VfsPath newName) throws IOException
    {
        throw new UnsupportedOperationException();
    }

    /**
     * Is this filesystem's backing store read-only?
     */
    public boolean isReadOnly()
    {
        throw new UnsupportedOperationException();
    }

    /**
     * Does this filesystem need flushing?
     */
    public boolean needsFlushing()
    {
        throw new UnsupportedOperationException();
    }

    /**
     * Flushes any changes back to the disk.
     */
    public void flushChanges() throws IOException
    {
        throw new UnsupportedOperationException();
    }

    /**
     * Discards any pending changes.
     */
    public void discardChanges() throws IOException
    {
        throw new UnsupportedOperationException();
    }

    public enum Capability
    {
        OP_CREATE,
        OP_CHECK,
        OP_LIST,
        OP_GETFILE,
        OP_PUTFILE,
        OP_GETDIRENT,
        OP_CREATEDIR,
        OP_DELETE,
        OP_GETFSDATA,
        OP_PUTFSDATA,
        OP_PUTATTRS,
        OP_MOVE;
    }

    public enum FileType
    {
        IS_FILE, IS_DIR
    }

    @Builder(setterPrefix = "set")
    public record Dirent(VfsPath path, String filename, int length, String mode, FileType fileType,
                         ImmutableMap<String, String> attributes) implements Comparable<Dirent>
    {
        @Override
        public int compareTo(Dirent other)
        {
            return this.filename.compareTo(other.filename);
        }

        @Override
        public boolean equals(Object obj)
        {
            if (obj == this)
                return true;
            if (obj instanceof Dirent other)
                return path.equals(other.path);
            return false;
        }

        @Override
        public int hashCode()
        {
            return path.hashCode();
        }
    }

    protected class FluxEngineFileSystemException extends FileSystemException
    {
        private final Exception cause;

        public FluxEngineFileSystemException(String file, Exception cause)
        {
            super(file);
            this.cause = cause;
        }

        @Override
        public Exception getCause()
        {
            return cause;
        }
    }
}
