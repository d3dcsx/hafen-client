package auto;

import haven.*;
import haven.Equipory.SLOTS;

import java.util.Optional;

import static haven.Equipory.SLOTS.*;

public class Equip {
    public static final Item BOW = new Equip.Item("Bow", "/huntersbow", "/rangersbow");
    public static final Item SLING = new Equip.Item("Sling", "/sling");
    public static final Item THROWN = new Equip.Item("Throwing weapon", "/tinkersthrowingaxe");
    public static final Item SWORD = new Equip.Item("Sword", "/bronzesword", "/fyrdsword", "/hirdsword");
    public static final Item SHIELD = new Equip.Item("Shield", "/roundshield");
    public static final Item SPEAR = new Equip.Item("Spear", "/boarspear");
    public static final Item TSACK = new Equip.Item("Traveller's Sack", "/travellerssack");

    /**Everything you can attack something at a distance with, best first. Add
     * to this - and to the Item types above - to teach the shoot action about
     * a weapon it doesn't know yet.*/
    public static final Item[] RANGED = {BOW, SLING, THROWN};

    //These items can't be placed into a belt
    private static final String[] FORBIDDEN = {
	"/bucket",
	"/pickingbasket",
	"/splint",
    };

    public static class Item {
	private final String name;
	private final String[] types;

	public Item(String name, String... types) {
	    this.name = name;
	    this.types = types;
	}
    }

    public static boolean isEquipped(GameUI gui, Item target) {
	Equipory equipory = gui.equipory;
	if(equipory == null) {return false;}
	for (SLOTS slot : new SLOTS[]{HAND_LEFT, HAND_RIGHT}) {
	    WItem w = equipory.slot(slot);
	    if(w != null && GobTag.ofType(w.item.resname(), target.types)) {return true;}
	}
	return false;
    }

    /**The ranged weapon already in hand, or null. Either hand counts, so a
     * throwing axe held on the right doesn't get swapped out for a bow.*/
    public static Item rangedInHand(GameUI gui) {
	for (Item item : RANGED) {
	    if(isEquipped(gui, item)) {return item;}
	}
	return null;
    }

    /**The ranged weapon in hand, or failing that the first one we could equip
     * out of the belt. Null when there is nothing to shoot with.*/
    public static Item ranged(GameUI gui) {
	Item held = rangedInHand(gui);
	return held != null ? held : rangedInBelt(gui);
    }

    private static Item rangedInBelt(GameUI gui) {
	for (Item item : RANGED) {
	    if(InvHelper.findFirstContained(InvHelper.ofType(item.types), InvHelper.BELT_CONTAINED(gui)).isPresent()) {
		return item;
	    }
	}
	return null;
    }

    /**Makes sure something to shoot with is in hand, equipping it off the belt
     * if it isn't. Runs inline so it can be a step inside a bigger bot.*/
    public static boolean readyRanged(GameUI gui, Bot bot) {
	if(rangedInHand(gui) != null) {return true;}
	Item available = rangedInBelt(gui);
	if(available == null) {
	    bot.cancel("No bow, sling or throwing weapon in your hands or belt");
	    return false;
	}
	if(!equip(gui, available, bot)) {return false;}
	//the swap takes a few round trips - make sure it actually landed
	if(!BotUtil.await(EQUIP_WAIT, () -> rangedInHand(gui) != null)) {
	    bot.cancel("Could not get the " + available.name + " into your hands");
	    return false;
	}
	return true;
    }

    private static final long EQUIP_WAIT = 3000;

    public static void twoHanded(GameUI gui, Item target) {
	Bot.execute((t, b) -> equip(gui, target, b)).start(gui.ui, true);
    }

    /**Takes an item out of the belt and into the hands. Runs inline so it can
     * be one step of a bigger bot; reports its own failures through the bot and
     * returns whether the item ended up in hand.*/
    static boolean equip(GameUI gui, Item target, Bot bot) {
	Equipory equipory = gui.equipory;
	if(equipory == null) {
	    bot.cancel();
	    return false;
	}

	WItem leftHand = equipory.slot(HAND_LEFT);
	String leftName = leftHand != null ? leftHand.item.resname() : null;

	if(GobTag.ofType(leftName, target.types)) {return true;} //already in hand

	if(checkForbidden(gui, leftName, HAND_LEFT)) {
	    bot.cancel();
	    return false;
	}

	WItem rightHand = equipory.slot(HAND_RIGHT);
	String rightName = rightHand != null ? rightHand.item.resname() : null;

	if(checkForbidden(gui, rightName, HAND_RIGHT)) {
	    bot.cancel();
	    return false;
	}

	Optional<InvHelper.ContainedItem> opt = InvHelper.findFirstContained(InvHelper.ofType(target.types), InvHelper.BELT_CONTAINED(gui));
	if(!opt.isPresent()) {
	    bot.cancel(target.name + " not found in belt.");
	    return false;
	}

	InvHelper.ContainedItem item = opt.get();

	if(leftHand != null && rightHand != null && leftHand.item != rightHand.item) {
	    if(!hasEmptySlot(equipory.slot(BELT))) {
		bot.cancel("You need an empty slot in your belt to swap to a " + target.name + ".");
		return false;
	    }
	    leftHand.take();
	    BotUtil.waitHeldChanged(gui);
	    item.putBack();
	    BotUtil.waitHeldChanged(gui);
	}

	item.take();
	equipory.sendDrop(HAND_LEFT);
	BotUtil.waitHeldChanged(gui);

	if(leftHand != null || rightHand != null) {
	    item.putBack();
	    BotUtil.waitHeldChanged(gui);
	}
	return true;
    }

    public static void twoItems(GameUI gui, Item first, Item second) {
	Bot bot = Bot.execute((t, b) -> {
	    Equipory equipory = gui.equipory;

	    WItem leftHand = equipory.slot(HAND_LEFT);
	    String leftName = leftHand != null ? leftHand.item.resname() : null;

	    if(checkForbidden(gui, leftName, HAND_LEFT)) {
		b.cancel();
		return;
	    }

	    WItem rightHand = equipory.slot(HAND_RIGHT);
	    String rightName = rightHand != null ? rightHand.item.resname() : null;

	    if(checkForbidden(gui, rightName, HAND_RIGHT)) {
		b.cancel();
		return;
	    }

	    SLOTS firstEquipped = GobTag.ofType(leftName, first.types) ? HAND_LEFT : GobTag.ofType(rightName, first.types) ? HAND_RIGHT : INVALID;
	    SLOTS secondEquipped = GobTag.ofType(rightName, second.types) ? HAND_RIGHT : GobTag.ofType(leftName, second.types) ? HAND_LEFT : INVALID;
	    if(first == second && firstEquipped == secondEquipped) {
		secondEquipped = INVALID;
	    }

	    if(firstEquipped != INVALID && secondEquipped != INVALID) {
		//both already equipped, nothing to do
		b.cancel();
		return;
	    }

	    InvHelper.ContainedItem item;
	    Optional<InvHelper.ContainedItem> opt = InvHelper.findFirstContained(InvHelper.ofType(first.types), InvHelper.BELT_CONTAINED(gui));
	    if(firstEquipped == INVALID) {
		if(opt.isPresent()) {
		    SLOTS firstSlot = secondEquipped == HAND_LEFT ? HAND_RIGHT : HAND_LEFT;
		    item = opt.get();
		    item.take();
		    BotUtil.waitHeldChanged(gui);
		    equipory.sendDrop(firstSlot);
		    BotUtil.waitHeldChanged(gui);
		    item.putBack();
		    BotUtil.pause(5);
		} else {
		    gui.ui.message(first.name + " not found in belt.", GameUI.MsgType.ERROR);
		}
	    }

	    opt = InvHelper.findFirstContained(InvHelper.ofType(second.types), InvHelper.BELT_CONTAINED(gui));
	    if(secondEquipped == INVALID) {
		if(opt.isPresent()) {
		    SLOTS secondSlot = firstEquipped == HAND_RIGHT ? HAND_LEFT : HAND_RIGHT;
		    item = opt.get();
		    item.take();
		    BotUtil.waitHeldChanged(gui);
		    equipory.sendDrop(secondSlot);
		    BotUtil.waitHeldChanged(gui);
		    item.putBack();
		} else if(first != second || firstEquipped != INVALID) {
		    gui.ui.message(second.name + " not found in belt.", GameUI.MsgType.ERROR);
		}
	    }
	});

	bot.start(gui.ui, true);
    }

    private static boolean hasEmptySlot(WItem belt) {
	return belt.item.contentswnd.children(Inventory.class).stream().anyMatch(i -> i.free() > 0);
    }

    private static boolean checkForbidden(GameUI gui, String name, SLOTS hand) {
	if(GobTag.ofType(name, FORBIDDEN)) {
	    gui.msg("Item in " + (hand == HAND_LEFT ? "left" : "right") + " hand can't be unequipped.", GameUI.MsgType.BAD);
	    return true;
	}
	return false;
    }
}
