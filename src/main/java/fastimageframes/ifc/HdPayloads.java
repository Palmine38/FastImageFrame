package fastimageframes.ifc;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.Optional;

public final class HdPayloads {

    private HdPayloads() {
    }

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> channel(String path) {
        return new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("imageframe", path));
    }

    private static <T> StreamCodec<RegistryFriendlyByteBuf, T> codec(StreamCodec<FriendlyByteBuf, T> codec) {
        return StreamCodec.of(codec::encode, codec::decode);
    }

    private static void writeInts(FriendlyByteBuf buf, IntList values) {
        buf.writeVarInt(values.size());
        for (int i = 0; i < values.size(); i++) {
            buf.writeInt(values.getInt(i));
        }
    }

    private static void writeInts(FriendlyByteBuf buf, IntSet values) {
        writeInts(buf, new IntArrayList(values));
    }

    private static IntArrayList readInts(FriendlyByteBuf buf) {
        int size = buf.readVarInt();
        IntArrayList values = new IntArrayList(Math.min(size, buf.readableBytes() / 4));
        for (int i = 0; i < size; i++) {
            values.add(buf.readInt());
        }
        return values;
    }

    public record ClientboundAcknowledgement(long id) implements CustomPacketPayload {
        public static final Type<ClientboundAcknowledgement> ID = channel("clientbound_ack");
        public static final StreamCodec<RegistryFriendlyByteBuf, ClientboundAcknowledgement> CODEC = codec(StreamCodec.of(
                (buf, p) -> buf.writeLong(p.id), buf -> new ClientboundAcknowledgement(buf.readLong())));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return ID;
        }
    }

    public record ServerboundAcknowledgement(long id) implements CustomPacketPayload {
        public static final Type<ServerboundAcknowledgement> ID = channel("serverbound_ack");
        public static final StreamCodec<RegistryFriendlyByteBuf, ServerboundAcknowledgement> CODEC = codec(StreamCodec.of(
                (buf, p) -> buf.writeLong(p.id), buf -> new ServerboundAcknowledgement(buf.readLong())));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return ID;
        }
    }

    public record ServerboundHdImageRequest(int mapId) implements CustomPacketPayload {
        public static final Type<ServerboundHdImageRequest> ID = channel("serverbound_hd_image");
        public static final StreamCodec<RegistryFriendlyByteBuf, ServerboundHdImageRequest> CODEC = codec(StreamCodec.of(
                (buf, p) -> buf.writeInt(p.mapId), buf -> new ServerboundHdImageRequest(buf.readInt())));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return ID;
        }
    }

    public record ClientboundHdImageResponse(int mapId, boolean requestAccepted, byte[] data, Optional<Integer> multipart) implements CustomPacketPayload {
        public static final Type<ClientboundHdImageResponse> ID = channel("clientbound_hd_image");
        public static final StreamCodec<RegistryFriendlyByteBuf, ClientboundHdImageResponse> CODEC = codec(StreamCodec.of(
                (buf, p) -> {
                    buf.writeInt(p.mapId);
                    buf.writeBoolean(p.requestAccepted);
                    buf.writeByteArray(p.data);
                    buf.writeBoolean(p.multipart.isPresent());
                    p.multipart.ifPresent(buf::writeInt);
                },
                buf -> new ClientboundHdImageResponse(buf.readInt(), buf.readBoolean(), buf.readByteArray(),
                        buf.readBoolean() ? Optional.of(buf.readInt()) : Optional.empty())));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return ID;
        }
    }

    public record ClientboundHdImageMultipartResponse(int mapId, int multipart, int index, byte[] data, boolean end) implements CustomPacketPayload {
        public static final Type<ClientboundHdImageMultipartResponse> ID = channel("clientbound_hd_image_multi");
        public static final StreamCodec<RegistryFriendlyByteBuf, ClientboundHdImageMultipartResponse> CODEC = codec(StreamCodec.of(
                (buf, p) -> {
                    buf.writeInt(p.mapId);
                    buf.writeInt(p.multipart);
                    buf.writeInt(p.index);
                    buf.writeByteArray(p.data);
                    buf.writeBoolean(p.end);
                },
                buf -> new ClientboundHdImageMultipartResponse(buf.readInt(), buf.readInt(), buf.readInt(), buf.readByteArray(), buf.readBoolean())));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return ID;
        }
    }

    public record ClientboundImageUpdatedSignal(IntSet indexes, IntSet mapIds) implements CustomPacketPayload {
        public static final Type<ClientboundImageUpdatedSignal> ID = channel("clientbound_update");
        public static final StreamCodec<RegistryFriendlyByteBuf, ClientboundImageUpdatedSignal> CODEC = codec(StreamCodec.of(
                (buf, p) -> {
                    writeInts(buf, p.indexes);
                    writeInts(buf, p.mapIds);
                },
                buf -> new ClientboundImageUpdatedSignal(new IntOpenHashSet(readInts(buf)), new IntOpenHashSet(readInts(buf)))));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return ID;
        }
    }

    public record ServerboundImageMapDetailsRequest(int index) implements CustomPacketPayload {
        public static final Type<ServerboundImageMapDetailsRequest> ID = channel("serverbound_imagemap_details");
        public static final StreamCodec<RegistryFriendlyByteBuf, ServerboundImageMapDetailsRequest> CODEC = codec(StreamCodec.of(
                (buf, p) -> buf.writeInt(p.index), buf -> new ServerboundImageMapDetailsRequest(buf.readInt())));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return ID;
        }
    }

    public record ClientboundImageMapDetailsResponse(int index, int width, int height, IntList mapIds) implements CustomPacketPayload {
        public static final Type<ClientboundImageMapDetailsResponse> ID = channel("clientbound_imagemap_details");
        public static final StreamCodec<RegistryFriendlyByteBuf, ClientboundImageMapDetailsResponse> CODEC = codec(StreamCodec.of(
                (buf, p) -> {
                    buf.writeInt(p.index);
                    buf.writeInt(p.width);
                    buf.writeInt(p.height);
                    writeInts(buf, p.mapIds);
                },
                buf -> new ClientboundImageMapDetailsResponse(buf.readInt(), buf.readInt(), buf.readInt(), readInts(buf))));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return ID;
        }
    }

    public static void register() {
        //#if MC >= 26.1
        PayloadTypeRegistry.clientboundPlay().register(ClientboundAcknowledgement.ID, ClientboundAcknowledgement.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ClientboundHdImageResponse.ID, ClientboundHdImageResponse.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ClientboundHdImageMultipartResponse.ID, ClientboundHdImageMultipartResponse.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ClientboundImageUpdatedSignal.ID, ClientboundImageUpdatedSignal.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ClientboundImageMapDetailsResponse.ID, ClientboundImageMapDetailsResponse.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(ServerboundAcknowledgement.ID, ServerboundAcknowledgement.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(ServerboundHdImageRequest.ID, ServerboundHdImageRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(ServerboundImageMapDetailsRequest.ID, ServerboundImageMapDetailsRequest.CODEC);
        //#else
        PayloadTypeRegistry.playS2C().register(ClientboundAcknowledgement.ID, ClientboundAcknowledgement.CODEC);
        PayloadTypeRegistry.playS2C().register(ClientboundHdImageResponse.ID, ClientboundHdImageResponse.CODEC);
        PayloadTypeRegistry.playS2C().register(ClientboundHdImageMultipartResponse.ID, ClientboundHdImageMultipartResponse.CODEC);
        PayloadTypeRegistry.playS2C().register(ClientboundImageUpdatedSignal.ID, ClientboundImageUpdatedSignal.CODEC);
        PayloadTypeRegistry.playS2C().register(ClientboundImageMapDetailsResponse.ID, ClientboundImageMapDetailsResponse.CODEC);
        PayloadTypeRegistry.playC2S().register(ServerboundAcknowledgement.ID, ServerboundAcknowledgement.CODEC);
        PayloadTypeRegistry.playC2S().register(ServerboundHdImageRequest.ID, ServerboundHdImageRequest.CODEC);
        PayloadTypeRegistry.playC2S().register(ServerboundImageMapDetailsRequest.ID, ServerboundImageMapDetailsRequest.CODEC);
        //#endif
    }

}
