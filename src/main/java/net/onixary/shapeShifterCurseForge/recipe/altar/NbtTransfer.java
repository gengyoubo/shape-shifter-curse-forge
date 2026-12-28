package net.onixary.shapeShifterCurseForge.recipe.altar;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Copies NBT (for example enchantments) from one altar ingredient onto the result.
 *
 * @param ingredient index of the source in the recipe's ingredient list
 * @param all        copy the whole tag; otherwise only {@code keys}
 */
public record NbtTransfer(int ingredient, boolean all, List<String> keys) {
    public NbtTransfer {
        keys = List.copyOf(keys);
    }

    /** Reads {@code transfer_nbt}; {@code ingredient} is resolved by the recipe type. */
    static NbtTransfer fromJson(JsonObject json, int ingredient) {
        List<String> keys = new ArrayList<>();
        if (json.has("transfer_nbt_keys")) {
            for (JsonElement key : GsonHelper.getAsJsonArray(json, "transfer_nbt_keys")) {
                keys.add(GsonHelper.convertToString(key, "transfer_nbt_keys"));
            }
        }
        return new NbtTransfer(ingredient, GsonHelper.getAsBoolean(json, "transfer_all_nbt", true), keys);
    }

    static int indexOf(JsonObject json, int size) {
        int index = GsonHelper.getAsInt(json, "index", 0);
        if (index < 0 || index >= size) throw new JsonParseException("transfer_nbt.index is out of range: " + index);
        return index;
    }

    static NbtTransfer fromNetwork(FriendlyByteBuf buffer) {
        return buffer.readBoolean() ? new NbtTransfer(buffer.readVarInt(), buffer.readBoolean(),
                buffer.readList(FriendlyByteBuf::readUtf)) : null;
    }

    static void toNetwork(FriendlyByteBuf buffer, NbtTransfer transfer) {
        buffer.writeBoolean(transfer != null);
        if (transfer == null) return;
        buffer.writeVarInt(transfer.ingredient);
        buffer.writeBoolean(transfer.all);
        buffer.writeCollection(transfer.keys, FriendlyByteBuf::writeUtf);
    }

    void apply(ItemStack source, ItemStack result) {
        CompoundTag from = source.getTag();
        if (from == null || from.isEmpty()) return;
        if (all) {
            result.getOrCreateTag().merge(from);
            return;
        }
        for (String key : keys) {
            Tag value = from.get(key);
            if (value != null) result.getOrCreateTag().put(key, value.copy());
        }
    }
}
