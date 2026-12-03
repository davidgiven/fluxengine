package com.cowlark.fluxengine.vfs;

import com.cowlark.fluxengine.algorithms.ReadWriteFluxOperation;
import com.cowlark.fluxengine.config.ConfigException;
import com.cowlark.fluxengine.config.FluxSourceSinkType;
import lombok.SneakyThrows;

import java.io.IOException;

public abstract class FilesystemOperation extends ReadWriteFluxOperation
{
    @Override
    @SneakyThrows
    public void run()
    {
        BlockDevice blockDevice = createBlockDevice();

        FilesystemProto fsConfig = configProto.getFilesystem();
        Filesystem filesystem = switch (fsConfig.getType())
        {
            case NOT_SET -> throw new ConfigException("no filesystem configured");
            case ACORNADFS -> new AcornAdfsFilesystem(fsConfig.getAcornadfs(), blockDevice);
            case ACORNDFS -> new AcornDfsFilesystem(fsConfig.getAcorndfs(), blockDevice);
            case BROTHER120 -> new Brother120Filesystem(fsConfig.getBrother120(), blockDevice);
            case FATFS -> new FatFilesystem(fsConfig.getFatfs(), blockDevice);
            case CPMFS -> new CpmFilesystem(fsConfig.getCpmfs(), blockDevice);
            case AMIGAFFS -> new AmigaFilesystem(fsConfig.getAmigaffs(), blockDevice);
            case MACHFS -> new MacHfsFilesystem(fsConfig.getMachfs(), blockDevice);
            case CBMFS -> new CbmFilesystem(fsConfig.getCbmfs(), blockDevice);
            case PRODOS -> new ProdosFilesystem(fsConfig.getProdos(), blockDevice);
            case SMAKY6 -> new Smaky6Filesystem(fsConfig.getSmaky6(), blockDevice);
            case APPLEDOS -> new AppleDosFilesystem(fsConfig.getAppledos(), blockDevice);
            case PHILE -> new PhileFilesystem(fsConfig.getPhile(), blockDevice);
            case LIF -> new LifFilesystem(fsConfig.getLif(), blockDevice);
            case MICRODOS -> new MicrodosFilesystem(fsConfig.getMicrodos(), blockDevice);
            case ZDOS -> new ZDosFilesystem(fsConfig.getZdos(), blockDevice);
            case ROLAND -> new RolandFilesystem(fsConfig.getRoland(), blockDevice);
            case FLEX -> new FlexFilesystem(fsConfig.getFlex(), blockDevice);
        };

        try
        {
            run(filesystem);
            filesystem.flushChanges();
        }
        catch (Exception e)
        {
            filesystem.discardChanges();
            throw e;
        }
    }

    public abstract void run(Filesystem filesystem) throws IOException;

    protected BlockDevice createBlockDevice()
    {
        BlockDevice blockDevice;
        if ((getConfig().getFluxSource().getType() != FluxSourceSinkType.FLUXTYPE_NOT_SET) ||
                (getConfig().getFluxSink().getType() != FluxSourceSinkType.FLUXTYPE_NOT_SET))
            blockDevice = new FluxBlockDevice(this);
        else
            blockDevice = new ImageBlockDevice(this);
        return blockDevice;
    }

}
