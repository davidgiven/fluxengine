package com.cowlark.fluxengine.vfs;

import com.google.common.collect.ImmutableSet;
import org.indunet.fastproto.ByteOrder;
import org.indunet.fastproto.annotation.BinaryType;
import org.indunet.fastproto.annotation.StringType;
import org.indunet.fastproto.annotation.UInt16Type;
import org.indunet.fastproto.annotation.UInt8Type;

/* Stub for the FLEX filesystem. */
public class FlexFilesystem extends Filesystem
{
    public FlexFilesystem()
    {
        super(ImmutableSet.of());
    }

    /* Offsets are relative to the start of the system information sector. The first
     * 16 bytes precede the record. */
    public static class SystemInformationRecord
    {
        @StringType(offset = 16, length = 11, charset = "ISO-8859-1") public String volumeLabel;
        @UInt16Type(offset = 27, byteOrder = ByteOrder.BIG) public int volumeNumber;
        @UInt8Type(offset = 29) public int firstFreeTrack;
        @UInt8Type(offset = 30) public int firstFreeSector;
        @UInt8Type(offset = 31) public int lastFreeTrack;
        @UInt8Type(offset = 32) public int lastFreeSector;
        @UInt16Type(offset = 33, byteOrder = ByteOrder.BIG) public int freeSectorCount;
        @UInt8Type(offset = 35) public int month;
        @UInt8Type(offset = 36) public int day;
        @UInt8Type(offset = 37) public int year;
        @UInt8Type(offset = 38) public int endTrack;
        @UInt8Type(offset = 39) public int endSector;
    }

    /* Each directory sector holds ten 24-byte entries from byte offset 16. Offsets
     * here are relative to one entry. Latin-1 preserves the 0xff deletion marker. */
    public static class DirectoryInformationRecord
    {
        @StringType(offset = 0, length = 8, charset = "ISO-8859-1") public String filename;
        @StringType(offset = 8, length = 3, charset = "ISO-8859-1") public String extension;
        @UInt8Type(offset = 13) public int startTrack;
        @UInt8Type(offset = 14) public int startSector;
        @UInt8Type(offset = 15) public int endTrack;
        @UInt8Type(offset = 16) public int endSector;
        @UInt16Type(offset = 17, byteOrder = ByteOrder.BIG) public int sectorCount;
        @UInt8Type(offset = 19) public int randomFileFlag;
        @UInt8Type(offset = 21) public int month;
        @UInt8Type(offset = 22) public int day;
        @UInt8Type(offset = 23) public int year;
    }

    /* A data sector starts with a link and a sequence number, followed by file data. */
    public static class SectorRecord
    {
        @UInt8Type(offset = 0) public int nextTrack;
        @UInt8Type(offset = 1) public int nextSector;
        @UInt16Type(offset = 2, byteOrder = ByteOrder.BIG) public int sequenceNumber;
        @BinaryType(offset = 4, length = 252) public byte[] data;
    }
}
