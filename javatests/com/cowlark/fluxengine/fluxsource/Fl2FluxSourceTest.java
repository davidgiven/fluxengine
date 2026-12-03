package com.cowlark.fluxengine.fluxsource;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.extensions.proto.ProtoTruth.assertThat;

import com.cowlark.fluxengine.config.ConfigProto;
import com.cowlark.fluxengine.config.DriveProto;
import com.cowlark.fluxengine.external.FluxFileProto;
import com.cowlark.fluxengine.external.FluxFileVersion;
import com.cowlark.fluxengine.external.TrackFluxProto;
import com.google.protobuf.ByteString;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@RunWith(JUnit4.class)
public class Fl2FluxSourceTest
{
    @org.junit.Rule public final org.junit.rules.TestRule loggerRule =
            com.cowlark.fluxengine.testing.TestHelpers.loggerRule();

    private static Path writeTemp(FluxFileProto file) throws IOException
    {
        Path path = Files.createTempFile("flux", ".fl2");
        Files.write(path, file.toByteArray());
        return path;
    }

    @Test
    public void readsTracks() throws IOException
    {
        TrackFluxProto track = TrackFluxProto
                .newBuilder()
                .setTrack(0)
                .setHead(0)
                .addFlux(ByteString.copyFrom(new byte[]{(byte) 0xb0}))
                .build();
        Path path = writeTemp(FluxFileProto
                .newBuilder()
                .setVersion(FluxFileVersion.VERSION_2)
                .addTrack(track)
                .setRotationalPeriodMs(200.0)
                .build());

        Fl2FluxSource source = new Fl2FluxSource(Fl2FluxSourceProto
                .newBuilder()
                .setFilename(path.toString())
                .build());

        FluxSourceIterator iterator =
                source.readFlux(FluxReadParameters.builder().setCylinder(0).setHead(0).build());
        assertThat(iterator.hasNext()).isTrue();
        assertThat(iterator.next()).isNotNull();
        assertThat(iterator.hasNext()).isFalse();
        assertThat(source.readFlux(FluxReadParameters
                .builder()
                .setCylinder(1)
                .setHead(0)
                .build())).isInstanceOf(EmptyFluxSourceIterator.class);

        assertThat(source.getExtraConfig())
                .comparingExpectedFieldsOnly()
                .isEqualTo(ConfigProto
                        .newBuilder()
                        .setDrive(DriveProto
                                .newBuilder()
                                .setTracks("c0h0")
                                .setRotationalPeriodMs(200.0)
                                .build())
                        .build());
    }

    @Test
    public void upgradesVersion1() throws IOException
    {
        /* A single flux segment containing a desync byte should be split into
         * two segments. */
        TrackFluxProto track = TrackFluxProto
                .newBuilder()
                .setTrack(0)
                .setHead(0)
                .addFlux(ByteString.copyFrom(new byte[]{(byte) 0xb0, 0x00, (byte) 0xb0}))
                .build();
        Path path = writeTemp(FluxFileProto
                .newBuilder()
                .setVersion(FluxFileVersion.VERSION_1)
                .addTrack(track)
                .build());

        Fl2FluxSource source = new Fl2FluxSource(Fl2FluxSourceProto
                .newBuilder()
                .setFilename(path.toString())
                .build());

        FluxSourceIterator iterator =
                source.readFlux(FluxReadParameters.builder().setCylinder(0).setHead(0).build());
        assertThat(iterator.hasNext()).isTrue();
        iterator.next();
        assertThat(iterator.hasNext()).isTrue();
        iterator.next();
        assertThat(iterator.hasNext()).isFalse();
    }
}
