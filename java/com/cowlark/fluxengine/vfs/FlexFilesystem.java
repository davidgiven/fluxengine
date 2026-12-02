package com.cowlark.fluxengine.vfs;

import com.cowlark.fluxengine.core.ByteWriter;
import com.cowlark.fluxengine.core.Bytes;
import com.cowlark.fluxengine.data.CylinderHeadSector;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import org.apache.commons.lang3.StringUtils;
import org.indunet.fastproto.ByteOrder;
import org.indunet.fastproto.FastProto;
import org.indunet.fastproto.annotation.BinaryType;
import org.indunet.fastproto.annotation.StringType;
import org.indunet.fastproto.annotation.StructArrayType;
import org.indunet.fastproto.annotation.UInt16Type;
import org.indunet.fastproto.annotation.UInt8Type;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;

/* Reads FLEX volume information, directory entries, and file data. */
public class FlexFilesystem extends Filesystem
{
    private static final int SECTOR_SIZE = 256;
    private static final int DATA_PAYLOAD_SIZE = 252;

    private final BlockDevice blockDevice;

    public FlexFilesystem(FlexFsProto config, BlockDevice blockDevice)
    {
        super(ImmutableSet.of(Capability.OP_LIST, Capability.OP_GETDIRENT, Capability.OP_GETFSDATA,
                Capability.OP_GETFILE));
        this.blockDevice = blockDevice;
    }

    @Override
    public ImmutableMap<String, Dirent> list(VfsPath path) throws IOException
    {
        /* FLEX keeps all files in a single directory. */
        if (!path.isRoot())
            throw new NoSuchFileException(path.toString());

        /* Index the live entries by their displayed filenames. */
        Directory directory = new Directory(blockDevice);
        ImmutableMap.Builder<String, Dirent> entries = ImmutableMap.builder();
        for (FlexDirent entry : directory.dirents)
            entries.put(entry.dirent.filename(), entry.dirent);
        return entries.buildOrThrow();
    }

    @Override
    public Dirent getDirent(VfsPath path) throws IOException
    {
        /* The root is virtual, and a file path has exactly one component. */
        if (path.isRoot())
            return ROOT_DIRENT;
        return findFile(path).dirent;
    }

    private FlexDirent findFile(VfsPath path) throws IOException
    {
        /* A FLEX file has exactly one path component. */
        if (path.segments().size() != 1)
            throw new InvalidPathException(path.toString(), "Bad path");
        Directory directory = new Directory(blockDevice);
        for (FlexDirent entry : directory.dirents)
            if (entry.dirent.path().equals(path))
                return entry;
        throw new NoSuchFileException(path.toString());
    }

    @Override
    public Bytes getFile(VfsPath path) throws IOException
    {
        /* Random-access files start with two map sectors, both numbered zero. */
        DirectoryInformationRecord entry = findFile(path).record;
        int mapSectors = entry.mapSectorCount();
        int dataSectors = entry.sectorCount - mapSectors;
        if (dataSectors < 0)
            throw new FileSystemException(path.toString(), null, "truncated FLEX file sector map");

        /* Follow the links and copy the full payload of each sector, including any padding. */
        Bytes data = new Bytes(dataSectors * DATA_PAYLOAD_SIZE);
        ByteWriter writer = data.writer();
        int track = entry.startTrack;
        int sector = entry.startSector;
        for (int sequence = 1 - mapSectors; sequence <= dataSectors; sequence++)
        {
            if (sector == 0)
                throw new FileSystemException(path.toString(), null, "truncated FLEX sector chain");
            SectorRecord record = FastProto.decode(
                    getSector(blockDevice, track, sector).toByteArray(), SectorRecord.class);
            int expectedSequence = Math.max(0, sequence);
            if (record.sequenceNumber != expectedSequence)
                throw new FileSystemException(path.toString(), null, String.format(
                        "expected FLEX record %d at %d/%d, found %d",
                        expectedSequence, track, sector, record.sequenceNumber));
            if (sequence > 0)
                writer.write(record.data);
            track = record.nextTrack;
            sector = record.nextSector;
        }

        /* The directory sector count must agree with the end-of-file link. */
        if (track != 0 || sector != 0)
            throw new FileSystemException(path.toString(), null, "unterminated FLEX sector chain");
        return data;
    }

    @Override
    public ImmutableMap<String, String> getFilesystemMetadata() throws IOException
    {
        /* Use the actual layout for capacity because track 0 can have fewer sectors. */
        SystemInformationRecord sir = new Directory(blockDevice).sir;
        int totalBlocks = blockDevice.getBlockCount();
        ImmutableMap.Builder<String, String> attributes = ImmutableMap.<String, String>builder()
                .put(FilesystemAttributes.VOLUME_NAME.name(),
                        StringUtils.substringBefore(sir.volumeLabel, "\0").stripTrailing())
                .put(FilesystemAttributes.TOTAL_BLOCKS.name(), Integer.toString(totalBlocks))
                .put(FilesystemAttributes.USED_BLOCKS.name(),
                        Integer.toString(totalBlocks - sir.freeSectorCount))
                .put(FilesystemAttributes.BLOCK_SIZE.name(),
                        Integer.toString(blockDevice.getBlockSize()))
                .put("flex.volume_number", Integer.toString(sir.volumeNumber))
                .put("flex.first_free_track", Integer.toString(sir.firstFreeTrack))
                .put("flex.first_free_sector", Integer.toString(sir.firstFreeSector))
                .put("flex.last_free_track", Integer.toString(sir.lastFreeTrack))
                .put("flex.last_free_sector", Integer.toString(sir.lastFreeSector))
                .put("flex.free_sector_count", Integer.toString(sir.freeSectorCount))
                .put("flex.end_track", Integer.toString(sir.endTrack))
                .put("flex.end_sector", Integer.toString(sir.endSector));
        String creationDate = formatCreationDate(sir.year, sir.month, sir.day);
        if (!creationDate.isEmpty())
            attributes.put("flex.creation_date", creationDate);
        return attributes.buildOrThrow();
    }

    private static String formatCreationDate(int year, int month, int day)
    {
        /* Expand two-digit years into 1975–2074. An empty string indicates an invalid date. */
        if (year >= 100)
            return "";
        int fullYear = (year >= 75 ? 1900 : 2000) + year;
        try
        {
            return LocalDate.of(fullYear, month, day).toString();
        }
        catch (DateTimeException ignored)
        {
            return "";
        }
    }

    /* Directory operations are read-only and never stage block changes. */
    @Override
    public boolean isReadOnly()
    {
        return true;
    }

    @Override
    public boolean needsFlushing()
    {
        return false;
    }

    @Override
    public void flushChanges()
    {
    }

    @Override
    public void discardChanges()
    {
    }

    /* Offsets are relative to the start of the system information sector. The first
     * 16 bytes precede the record. */
    public static class SystemInformationRecord
    {
        @StringType(offset = 16, length = 11, charset = "ISO-8859-1")
        public String volumeLabel;
        @UInt16Type(offset = 27, byteOrder = ByteOrder.BIG)
        public int volumeNumber;
        @UInt8Type(offset = 29)
        public int firstFreeTrack;
        @UInt8Type(offset = 30)
        public int firstFreeSector;
        @UInt8Type(offset = 31)
        public int lastFreeTrack;
        @UInt8Type(offset = 32)
        public int lastFreeSector;
        @UInt16Type(offset = 33, byteOrder = ByteOrder.BIG)
        public int freeSectorCount;
        @UInt8Type(offset = 35)
        public int month;
        @UInt8Type(offset = 36)
        public int day;
        @UInt8Type(offset = 37)
        public int year;
        @UInt8Type(offset = 38)
        public int endTrack;
        @UInt8Type(offset = 39)
        public int endSector;
    }

    /* Each directory sector holds ten 24-byte entries from byte offset 16. Offsets
     * here are relative to one entry. Latin-1 preserves the 0xff deletion marker. */
    public static class DirectoryInformationRecord
    {
        @StringType(offset = 0, length = 8, charset = "ISO-8859-1")
        public String filename;
        @StringType(offset = 8, length = 3, charset = "ISO-8859-1")
        public String extension;
        @UInt8Type(offset = 13)
        public int startTrack;
        @UInt8Type(offset = 14)
        public int startSector;
        @UInt8Type(offset = 15)
        public int endTrack;
        @UInt8Type(offset = 16)
        public int endSector;
        @UInt16Type(offset = 17, byteOrder = ByteOrder.BIG)
        public int sectorCount;
        @UInt8Type(offset = 19)
        public int randomFileFlag;
        @UInt8Type(offset = 21)
        public int month;
        @UInt8Type(offset = 22)
        public int day;
        @UInt8Type(offset = 23)
        public int year;

        /* A non-zero indicator means the file starts with a two-sector map. */
        int mapSectorCount()
        {
            return randomFileFlag == 0 ? 0 : 2;
        }
    }

    /* A directory sector stores its link before the ten directory entries. */
    public static class DirectorySectorRecord
    {
        @UInt8Type(offset = 0)
        public int nextTrack;
        @UInt8Type(offset = 1)
        public int nextSector;
        @StructArrayType(offset = 16, length = 10, element = DirectoryInformationRecord.class)
        public DirectoryInformationRecord[] entries;
    }

    /* A data sector starts with a link and a sequence number, followed by file data. */
    public static class SectorRecord
    {
        @UInt8Type(offset = 0)
        public int nextTrack;
        @UInt8Type(offset = 1)
        public int nextSector;
        @UInt16Type(offset = 2, byteOrder = ByteOrder.BIG)
        public int sequenceNumber;
        @BinaryType(offset = 4, length = DATA_PAYLOAD_SIZE)
        public byte[] data;
    }

    /* Read a FLEX sector by its track and sector ID. Sector IDs continue across
     * sides, so the link does not need to store a head number. */
    private static Bytes getSector(BlockDevice blockDevice, int track, int sector) throws IOException
    {
        for (int head = 0; head < blockDevice.diskLayout.numLogicalHeads; head++)
        {
            CylinderHeadSector location = new CylinderHeadSector(track, head, sector);
            Long blockId = blockDevice.diskLayout.blockIdByLogicalSectorLocation.get(location);
            if (blockId != null)
            {
                Bytes data = blockDevice.getBlock(blockId.intValue());
                if (data.size() != SECTOR_SIZE)
                    throw new FileSystemException("invalid FLEX sector size at " + location);
                return data;
            }
        }
        throw new FileSystemException(String.format("FLEX sector %d/%d not found", track, sector));
    }

    static class FlexDirent
    {
        final DirectoryInformationRecord record;
        final Dirent dirent;

        FlexDirent(DirectoryInformationRecord record)
        {
            /* Preserve the parsed metadata and build the VFS name from its two components. */
            this.record = record;
            String filename = StringUtils.substringBefore(record.filename, "\0").stripTrailing();
            String extension = StringUtils.substringBefore(record.extension, "\0").stripTrailing();
            if (!extension.isEmpty())
                filename += "." + extension;

            /* The exported size excludes map sectors and includes any final data padding. */
            int length = Math.max(0, record.sectorCount - record.mapSectorCount())
                    * DATA_PAYLOAD_SIZE;
            ImmutableMap.Builder<String, String> attributes = ImmutableMap.<String, String>builder()
                    .put(FileAttributes.FILENAME.name(), filename)
                    .put(FileAttributes.LENGTH.name(), Integer.toString(length))
                    .put(FileAttributes.FILE_TYPE.name(), "file")
                    .put("flex.start_track", Integer.toString(record.startTrack))
                    .put("flex.start_sector", Integer.toString(record.startSector))
                    .put("flex.end_track", Integer.toString(record.endTrack))
                    .put("flex.end_sector", Integer.toString(record.endSector))
                    .put("flex.sector_count", Integer.toString(record.sectorCount))
                    .put("flex.random_file_flag", Integer.toString(record.randomFileFlag));
            String creationDate = formatCreationDate(record.year, record.month, record.day);
            if (!creationDate.isEmpty())
                attributes.put(FileAttributes.CTIME.name(), creationDate);

            /* Expose the parsed metadata through the VFS directory entry. */
            dirent = Dirent.builder()
                    .setPath(VfsPath.root().resolve(filename))
                    .setFilename(filename)
                    .setLength(length)
                    .setMode("")
                    .setFileType(FileType.IS_FILE)
                    .setAttributes(attributes.buildOrThrow())
                    .build();
        }
    }

    static class Directory
    {
        final SystemInformationRecord sir;
        final ImmutableList<FlexDirent> dirents;

        Directory(BlockDevice blockDevice) throws IOException
        {
            /* Read the SIR at track 0, sector 3. The directory chain starts at sector 5. */
            sir = FastProto.decode(getSector(blockDevice, 0, 3).toByteArray(), SystemInformationRecord.class);
            ImmutableList.Builder<FlexDirent> entries = ImmutableList.builder();
            Set<Integer> visited = new HashSet<>();
            int track = 0;
            int sector = 5;
            while (track != 0 || sector != 0)
            {
                /* Reject broken links and cycles before reading the next directory sector. */
                if (sector == 0 || !visited.add((track << 8) | sector))
                    throw new FileSystemException(String.format("invalid FLEX directory link %d/%d", track, sector));
                DirectorySectorRecord directorySector = FastProto.decode(getSector(blockDevice,
                        track,
                        sector).toByteArray(), DirectorySectorRecord.class);

                /* Skip unused and deleted entries, then follow the sector's two-byte link. */
                for (DirectoryInformationRecord entry : directorySector.entries)
                {
                    if (entry.filename.isEmpty())
                        continue;
                    char marker = entry.filename.charAt(0);
                    if (marker != 0 && marker != 0xff)
                        entries.add(new FlexDirent(entry));
                }
                track = directorySector.nextTrack;
                sector = directorySector.nextSector;
            }
            dirents = entries.build();
        }
    }
}
