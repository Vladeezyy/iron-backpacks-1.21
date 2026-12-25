package gr8pefish.ironbackpacks.container;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import com.google.common.base.Preconditions;

import gr8pefish.ironbackpacks.IronBackpacks;
import gr8pefish.ironbackpacks.api.backpack.BackpackInfo;
import gr8pefish.ironbackpacks.api.backpack.IBackpack;
import gr8pefish.ironbackpacks.api.backpack.inventory.BackpackInventory;
import gr8pefish.ironbackpacks.api.backpack.variant.BackpackSize;
import gr8pefish.ironbackpacks.core.RegistrarIronBackpacks;
import gr8pefish.ironbackpacks.network.EquippedBackpackClient;
import gr8pefish.ironbackpacks.platform.Services;
import gr8pefish.ironbackpacks.util.InventoryBlacklist;
import gr8pefish.ironbackpacks.util.Utils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * The backpack's container class, holding all the slots of the backpack.
 */
public class ContainerBackpack extends AbstractContainerMenu {

    /** The 1.12 GuiHandler ids: a right clicked backpack, the open key's backpack from the inventory, the equipped one. */
    public enum Mode { HELD, INVENTORY, EQUIPPED }

    // Fields

    @Nonnull
    private final BackpackInfo backpackInfo;
    @Nonnull
    private final BackpackSize backpackSize;
    @Nonnull
    private final ItemStack backpackStack;
    /**
     * Offhand used or not.
     */
    private int blocked = -1;
    private ItemStack blockedStack = ItemStack.EMPTY;
    /** Where the backpack is: in the inventory (held or not) or equipped. */
    private Mode mode = Mode.HELD;

    // Constructor

    public ContainerBackpack(int windowId, @Nonnull ItemStack backpackStack, @Nonnull Inventory inventoryPlayer, @Nullable InteractionHand hand) {
        super(RegistrarIronBackpacks.BACKPACK_MENU.get(), windowId);
        Preconditions.checkNotNull(backpackStack, "backpackStack cannot be null");
        Preconditions.checkNotNull(inventoryPlayer, "inventoryPlayer cannot be null");

        BackpackInfo backpackInfo = BackpackInfo.fromStack(backpackStack);
        BackpackInventory itemHandler = backpackInfo.getInventory();

        Preconditions.checkNotNull(backpackInfo, "backpackInfo cannot be null");
        Preconditions.checkNotNull(itemHandler, "itemHandler cannot be null");

        this.backpackInfo = backpackInfo;
        this.backpackStack = backpackStack;
        this.backpackSize = backpackInfo.getVariant().getBackpackSize();

        setupSlots(inventoryPlayer, itemHandler, hand);
        // Every change goes into the backpack at once (1.12 only saved on close): a copy of the backpack made while
        // the GUI is open (dropped, moved by a sorting mod) carries the current contents, never an older state
        // (gr8pefish/IronBackpacks#255, #221).
        itemHandler.setOnChange(this::save);
    }

    private void save() {
        if (backpackStack.getItem() instanceof IBackpack backpack)
            backpack.updateBackpack(backpackStack, backpackInfo);
    }

    /**
     * Whether the opened backpack (this very stack, not an equal one) is still with the player. Dropping it, moving it
     * out with another mod or replacing it closes the GUI, so its slots can't be emptied into the inventory while a
     * copy lies on the ground (gr8pefish/IronBackpacks#234, #268).
     */
    private boolean backpackPresent(@Nonnull Player player) {
        if (backpackStack.isEmpty())
            return false;
        if (mode == Mode.EQUIPPED)
            return Services.PLATFORM.getEquippedBackpack(player) == backpackStack;
        Inventory inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++)
            if (inventory.getItem(i) == backpackStack)
                return true;
        return false;
    }

    // Opening (1.12 GuiHandler: the server and the client each look up the backpack for the gui id and hand)

    /** The backpack a gui id / hand opens for the player, empty if none. */
    @Nonnull
    public static ItemStack getBackpackFor(@Nonnull Player player, @Nonnull Mode mode, @Nonnull InteractionHand hand) {
        return switch (mode) {
            case HELD, INVENTORY -> Utils.getNonequippedBackpackFromInventory(player, hand);
            case EQUIPPED -> player.level().isClientSide() ? EquippedBackpackClient.equipped : Services.PLATFORM.getEquippedBackpack(player);
        };
    }

    @Nullable
    private static ContainerBackpack create(int windowId, @Nonnull Player player, @Nonnull Mode mode, @Nonnull InteractionHand hand) {
        ItemStack selected = getBackpackFor(player, mode, hand);
        if (selected.isEmpty())
            return null;

        ContainerBackpack container = switch (mode) {
            case HELD, EQUIPPED -> new ContainerBackpack(windowId, selected, player.getInventory(), hand);
            case INVENTORY -> new ContainerBackpack(windowId, selected, player.getInventory(), null).setBlockedStack(selected);
        };
        container.mode = mode;
        return container;
    }

    /** What the client needs to find the same backpack: the gui id and the hand. */
    public record OpenData(Mode mode, InteractionHand hand) {
        public static final net.minecraft.network.codec.StreamCodec<io.netty.buffer.ByteBuf, OpenData> STREAM_CODEC =
                net.minecraft.network.codec.StreamCodec.composite(
                        net.minecraft.network.codec.ByteBufCodecs.VAR_INT.map(i -> Mode.values()[i], Mode::ordinal), OpenData::mode,
                        net.minecraft.network.codec.ByteBufCodecs.VAR_INT.map(i -> InteractionHand.values()[i], InteractionHand::ordinal), OpenData::hand,
                        OpenData::new);
    }

    public static void open(@Nonnull ServerPlayer player, @Nonnull Mode mode, @Nonnull InteractionHand hand) {
        ItemStack selected = getBackpackFor(player, mode, hand);
        if (selected.isEmpty())
            return;

        if (mode != Mode.HELD) {
            // the open key: 1.12 skipped the latch check of a right click (anyone's latched backpack opened) and the
            // opening sound (gr8pefish/IronBackpacks#243)
            BackpackInfo info = BackpackInfo.headerOf(selected);
            if (info.hasUpgrade(RegistrarIronBackpacks.get(RegistrarIronBackpacks.UPGRADE_LOCK)) && !player.getUUID().equals(info.getOwner()))
                return;
            // to this player only (26.x has no ServerPlayer.playNotifySound)
            player.connection.send(new net.minecraft.network.protocol.game.ClientboundSoundPacket(
                    net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.wrapAsHolder(RegistrarIronBackpacks.BACKPACK_OPEN.get()),
                    net.minecraft.sounds.SoundSource.NEUTRAL, player.getX(), player.getY(), player.getZ(), 1.0F, 1.0F, player.getRandom().nextLong()));
        }

        Services.PLATFORM.openBackpackMenu(player, new SimpleMenuProvider((windowId, inventory, p) -> create(windowId, p, mode, hand), selected.getHoverName()),
                new OpenData(mode, hand));
    }

    /** The client's menu for an open packet. */
    @Nonnull
    public static ContainerBackpack fromNetwork(int windowId, @Nonnull Inventory inventory, @Nonnull OpenData data) {
        ContainerBackpack container = create(windowId, inventory.player, data.mode(), data.hand());
        // no backpack on this side (1.12 returned no gui): an empty one keeps the window consistent until it closes
        return container != null ? container : new ContainerBackpack(windowId, new ItemStack(RegistrarIronBackpacks.BACKPACK.get()), inventory, null);
    }

    // Override

    @Override
    public boolean stillValid(@Nonnull Player player) {
        // the server closes the GUI when this turns false (1.12: always true); the client has its own copies
        return player.level().isClientSide() || backpackPresent(player);
    }

    @Nonnull
    @Override
    public ItemStack quickMoveStack(@Nonnull Player player, int slotIndex) {
        Slot slot = this.getSlot(slotIndex);

        if (!slot.mayPickup(player))
            return slot.getItem();

        if (slotIndex == blocked)
            return ItemStack.EMPTY;

        if (!slot.hasItem())
            return ItemStack.EMPTY;

        ItemStack stack = slot.getItem();
        if (!stack.isEmpty() && ItemStack.matches(stack, blockedStack))
            return ItemStack.EMPTY;

        ItemStack newStack = stack.copy();

        if (InventoryBlacklist.INSTANCE.isBlacklisted(slot.getItem()))
            return ItemStack.EMPTY;
        else if (slotIndex < backpackSize.getTotalSize()) {
            if (!this.moveItemStackTo(stack, backpackSize.getTotalSize(), this.slots.size(), true))
                return ItemStack.EMPTY;
            slot.setChanged();
        } else if (!this.moveItemStackTo(stack, 0, backpackSize.getTotalSize(), false))
            return ItemStack.EMPTY;

        if (stack.isEmpty())
            slot.set(ItemStack.EMPTY);
        else
            slot.setChanged();

        slot.onTake(player, newStack);
        return newStack;
    }

    @Override
    public void clicked(int slotId, int button, @Nonnull ContainerInput flag, @Nonnull Player player) {
        if (slotId < 0 || slotId >= slots.size()) {
            super.clicked(slotId, button, flag, player);
            return;
        }

        // clicks that arrive in the same tick as the backpack left (before stillValid closes the GUI) do nothing
        if (!player.level().isClientSide() && !backpackPresent(player))
            return;

        Slot slot = slots.get(slotId);
        if (!canTake(slotId, slot, button, player, flag))
            return;

        super.clicked(slotId, button, flag, player);
    }

    @Override
    public void removed(@Nonnull Player playerIn) {
        super.removed(playerIn);
        if (!(backpackStack.getItem() instanceof IBackpack)) {
            IronBackpacks.LOGGER.debug("Attempted to close backpack on non-IBackpack item {}. Changes will not persist.");
            return;
        }
        ((IBackpack) backpackStack.getItem()).updateBackpack(backpackStack, backpackInfo);
    }

    // Helper

    public boolean canTake(int slotId, Slot slot, int button, Player player, ContainerInput clickType) {
        // Block interaction with open backpack slot
        if (slotId == blocked)
            return false;

        ItemStack slotStack = slot.getItem();
        if (!slotStack.isEmpty() && ItemStack.matches(slotStack, blockedStack))
            return false;

        // Block placing of backpacks and blacklisted stacks into backpack inventory
        if (slotId <= backpackSize.getTotalSize() - 1) {
            if (InventoryBlacklist.INSTANCE.isBlacklisted(getCarried()))
                return false;

            if (getCarried().getItem() instanceof IBackpack) // TODO - Check for nesting upgrades and properly handle
                return false;
        }

        // Moving items by shift clicking them
        if(clickType == ContainerInput.QUICK_MOVE){
            if (slotStack.getItem() instanceof IBackpack) // TODO - Check for nesting upgrades and properly handle
                return false;
        }

        // Hotbar swapping via number keys (1.21 also swaps with the offhand: button 40, a slot outside this container)
        if (clickType == ContainerInput.SWAP) {
            ItemStack hotbarStack;
            if (button == Inventory.SLOT_OFFHAND) {
                hotbarStack = player.getOffhandItem();
            } else {
                int hotbarId = backpackSize.getTotalSize() + 27 + button; // Backpack slots + main inventory + hotbar id
                // Block swapping with open backpack slot
                if (blocked == hotbarId)
                    return false;

                Slot hotbarSlot = getSlot(hotbarId);
                hotbarStack = hotbarSlot.getItem();
            }
            if (!hotbarStack.isEmpty() && ItemStack.matches(hotbarStack, blockedStack))
                return false;

            // Block swapping of backpacks and blacklisted stacks into backpack inventory
            if (slotId <= backpackSize.getTotalSize() - 1) {
                if (InventoryBlacklist.INSTANCE.isBlacklisted(slotStack) || InventoryBlacklist.INSTANCE.isBlacklisted(hotbarStack))
                    return false;

                if (slotStack.getItem() instanceof IBackpack || hotbarStack.getItem() instanceof IBackpack) // TODO - Check for nesting upgrades and properly handle
                    return false;
            }
        }

        return true;
    }

    /**
     * The display name of the backpack.
     *
     * @return - The name as a Component
     */
    @Nonnull
    public Component getName() {
        return backpackStack.getHoverName();
    }

    /**
     * Gets the {@link BackpackSize} of the backpack.
     *
     * @return - The BackpackSize
     */
    public BackpackSize getBackpackSize() {
        return backpackSize;
    }

    @Nonnull
    public ItemStack getBackpackStack() {
        return backpackStack;
    }

    // Setup slots
    // All credit for code below here goes to copygirl (comments/javadocs/precondition checks mine though)

    /**
     * Sets up the backpack's slots, delegating where necessary.
     *
     * @param inventoryPlayer - The player's inventory
     * @param itemHandler     - The inventory of the backpack
     */
    private void setupSlots(@Nonnull Inventory inventoryPlayer, @Nonnull BackpackInventory itemHandler, @Nullable InteractionHand hand) {
        Preconditions.checkNotNull(inventoryPlayer, "inventoryPlayer cannot be null");
        Preconditions.checkNotNull(itemHandler, "itemHandler cannot be null");

        setupBackpackSlots(itemHandler);
        setupPlayerSlots(inventoryPlayer, hand);
    }

    /**
     * Sets up the slots for the backpack specifically.
     *
     * @param itemHandler - The {@link BackpackInventory} for the backpack.
     */
    private void setupBackpackSlots(@Nonnull BackpackInventory itemHandler) {
        Preconditions.checkNotNull(itemHandler, "itemHandler cannot be null");

        int xOffset = 1 + getContainerInvXOffset();
        int yOffset = 1 + getBorderTop();
        for (int y = 0; y < backpackSize.getRows(); y++, yOffset += 18)
            for (int x = 0; x < backpackSize.getColumns(); x++)
                addSlot(new Slot(itemHandler, x + y * backpackSize.getColumns(), xOffset + x * 18, yOffset, Slot.Section.CONTAINER));
    }

    /**
     * Sets up the slots for the player specifically.
     *
     * @param inventoryPlayer - the {@link Inventory} for the player.
     */
    private void setupPlayerSlots(@Nonnull Inventory inventoryPlayer, @Nullable InteractionHand hand) {
        Preconditions.checkNotNull(inventoryPlayer, "inventoryPlayer cannot be null");

        int xOffset = 1 + getPlayerInvXOffset();
        int yOffset = 1 + getBorderTop() + getContainerInvHeight() + getBufferInventory();

        //Inventory
        for (int y = 0; y < 3; y++, yOffset += 18)
            for (int x = 0; x < 9; x++)
                addSlot(new Slot(inventoryPlayer, x + y * 9 + 9, xOffset + x * 18, yOffset, Slot.Section.INVENTORY));

        //Hotbar
        yOffset += getBufferHotbar();
        for (int x = 0; x < 9; x++) {
            Slot slot = addSlot(new Slot(inventoryPlayer, x, xOffset + x * 18, yOffset, Slot.Section.HOTBAR) {
                @Override
                public boolean mayPickup(@Nonnull final Player playerIn) {
                    ItemStack slotStack = getItem();
                    return index != blocked && (!slotStack.isEmpty() && !ItemStack.matches(slotStack, blockedStack));
                }
            });
            if (x == inventoryPlayer.getSelectedSlot() && hand == InteractionHand.MAIN_HAND)
                blocked = slot.index;
        }
    }

    public ContainerBackpack setBlockedStack(ItemStack blockedStack) {
        this.blockedStack = blockedStack;
        return this;
    }

    // GUI/slot setup helpers

    /**
     * Returns the size of the top border in pixels.
     */
    public int getBorderTop() {
        return 17;
    }

    /**
     * Returns the size of the side border in pixels.
     */
    public int getBorderSide() {
        return 7;
    }

    /**
     * Returns the size of the bottom border in pixels.
     */
    public int getBorderBottom() {
        return 7;
    }

    /**
     * Returns the space between container and player inventory in pixels.
     */
    public int getBufferInventory() {
        return 13;
    }

    /**
     * Returns the space between player inventory and hotbar in pixels.
     */
    public int getBufferHotbar() {
        return 4;
    }

    /**
     * Returns the size of the maximum number of columns possible.
     */
    public int getMaxColumns() {
        return BackpackSize.MAX.getColumns();
    }

    /**
     * Returns the size of the maximum number of rows possible.
     */
    public int getMaxRows() {
        return BackpackSize.MAX.getRows();
    }

    /**
     * Returns the total width of the container in pixels.
     */
    public int getWidth() {
        return Math.max(backpackSize.getColumns(), 9) * 18 + getBorderSide() * 2;
    }

    /**
     * Returns the total height of the container in pixels.
     */
    public int getHeight() {
        return getBorderTop() + (backpackSize.getRows() * 18) +
                getBufferInventory() + (4 * 18) +
                getBufferHotbar() + getBorderBottom();
    }

    /**
     * Returns the size of the container's width, only the inventory/slots, not the border, in pixels.
     */
    public int getContainerInvWidth() {
        return backpackSize.getColumns() * 18;
    }

    /**
     * Returns the size of the container's height, only the inventory/slots, not the border, in pixels.
     */
    public int getContainerInvHeight() {
        return backpackSize.getRows() * 18;
    }

    /**
     * Returns the size of the x offset for the backpack container in pixels.
     */
    public int getContainerInvXOffset() {
        return getBorderSide() + Math.max(0, (getPlayerInvWidth() - getContainerInvWidth()) / 2);
    }

    /**
     * Returns the size of the x offset for the player's inventory in pixels.
     */
    public int getPlayerInvXOffset() {
        return getBorderSide() + Math.max(0, (getContainerInvWidth() - getPlayerInvWidth()) / 2);
    }

    /**
     * Returns the size of the player's inventory width, not including the borders, in pixels.
     */
    public int getPlayerInvWidth() {
        return 9 * 18;
    }

    /**
     * Returns the size of the player's inventory height, including the hotbar, in pixels.
     */
    public int getPlayerInvHeight() {
        return 4 * 18 + getBufferHotbar();
    }

}
