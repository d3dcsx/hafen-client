package auto;

import haven.*;
import haven.res.ui.tt.level.Level;
import me.ender.ClientUtils;
import me.ender.ItemHelpers;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static auto.GobHelper.*;
import static auto.InvHelper.*;

public class Actions {
    public static void fuelGob(GameUI gui, String name, String fuel, int count) {
	List<ITarget> targets = getNearest(gui, name, 1, 33);
	
	if(!targets.isEmpty()) {
	    Bot.process(targets).actions(fuelWith(gui, fuel, count)).start(gui.ui);
	} else {
	    gui.error("Cannot find target to add fuel to");
	}
    }

    public static void pickup(GameUI gui, String filter, boolean pickAll) {
	pickup(gui, resIdStartsWith(filter), pickAll);
    }

    static void pickup(GameUI gui, Predicate<Gob> filter, boolean pickAll) {
	List<ITarget> targets = gui.ui.sess.glob.oc.stream()
	    .filter(filter)
	    .filter(gob -> pickAll || PositionHelper.distanceToPlayer(gob) <= CFG.AUTO_PICK_RADIUS.get())
	    .filter(g -> pickAll || BotUtil.isOnRadar(g))
	    .sorted(PositionHelper.byDistanceToPlayer)
	    .map(GobTarget::new)
	    .collect(Collectors.toList());

	Bot.process(targets).actions(
	    ITarget::rclick_shift,
	    (target, bot) -> Targets.gob(target).waitRemoval()
	).start(gui.ui);
    }
    
    public static void pickup(GameUI gui) {
	pickup(gui, gobIs(GobTag.PICKUP), false);
    }
    
    public static void openGate(GameUI gui) {
	List<ITarget> targets = gui.ui.sess.glob.oc.stream()
	    .filter(gobIs(GobTag.GATE))
	    .filter(gob -> !gob.isVisitorGate())
	    .filter(gob -> PositionHelper.distanceToPlayer(gob) <= 35)
	    .sorted(PositionHelper.byDistanceToPlayer)
	    .limit(1)
	    .map(GobTarget::new)
	    .collect(Collectors.toList());
	
	Bot.process(targets).actions(ITarget::rclick).start(gui.ui, true);
    }

    public static void saltFood(GameUI gui) {
	List<ITarget> targets = ItemHelpers.findAll(gui.ui, w -> ItemData.hasFoodInfo(w.item) && !ItemData.isSalted(w.item))
	    .map(ItemTarget::new)
	    .collect(Collectors.toList());

	Bot.process(targets)
	    .actions(
		(t, b) -> {if(!InvHelper.pickItemOnCursor(b.gui(), "Salt")) {b.cancel("No salt!");}},
		ITarget::interact
	    )
	    .start(gui.ui);
    }
    
    public static void refillDrinks(GameUI gui) {
	if(gui.hand() != null || gui.cursor != null) {
	    gui.error("You must have empty cursor to refill drinks!");
	    return;
	}
	
	Coord2d waterTile = null;
	Gob barrel = null;
	boolean needWalk = false;
	Gob player = gui.map.player();
	Bot.BotAction interact;
	
	if(MapHelper.isPlayerOnFreshWaterTile(gui)) {
	    waterTile = player.rc;
	} else {
	    needWalk = true;
	    List<ITarget> objs = getNearest(gui, 1, 32, GobTag.HAS_WATER);
	    if(!objs.isEmpty()) {
		barrel = Targets.gob(objs.get(0));
	    }
	    if(barrel == null) {
		waterTile = MapHelper.nearbyWaterTile(gui);
	    }
	}
	
	final Coord2d tile = barrel != null ? barrel.rc : waterTile;
	
	if(waterTile != null) {
	    interact = (t, b) -> gui.map.wdgmsg("itemact", Coord.z, tile.floor(OCache.posres), 0);
	} else if(barrel != null) {
	    final Gob gob = barrel;
	    interact = (t, b) -> gob.itemact(UI.MOD_META);
	} else {
	    gui.error("You must be near tile or barrel with fresh water to refill drinks!");
	    return;
	}

	List<ITarget> targets = Stream.of(
		POUCHES_CONTAINED(gui).get().stream().filter(InvHelper::isDrinkContainer),
		INVENTORY_CONTAINED(gui).get().stream().filter(InvHelper::isDrinkContainer),
		BELT_CONTAINED(gui).get().stream().filter(InvHelper::isDrinkContainer),
		HANDS_CONTAINED(gui).get().stream().filter(InvHelper::isBucket)
	    ).flatMap(x -> x)
	    .filter(x -> InvHelper.canBeFilledWith(x, ItemData.WATER))
	    .map(ContainedTarget::new)
	    .collect(Collectors.toList());
	
	if(targets.isEmpty()) {
	    gui.error("No non-full drink containers to refill!");
	    return;
	}
	
	Bot refillBot = Bot.process(targets).actions(
	    ITarget::take,
	    BotUtil.WaitHeldChanged,
	    interact,
	    BotUtil.doWait(70),
	    ITarget::putBack,
	    BotUtil.WaitHeldChanged
	);
	if(needWalk) {
	    refillBot.setup(
		(t, b) -> gui.map.click(tile, 1, Coord.z, tile.floor(OCache.posres), 1, 0),
		waitGobPose(player, 1500, "/walking", "/running"),
		waitGobNoPose(player, 1500, "/walking", "/running")
	    );
	}
	refillBot.start(gui.ui, true);
    }
    
    /**Water containers hold their contents at a quality of their own, and
     * topping a poor one up from a better source just averages the two down.
     * So dump anything worse than the source before refilling it.*/
    public static void fillWaterContainers(GameUI gui) {
	if(gui.hand() != null || gui.cursor != null) {
	    gui.error("You must have empty cursor to fill water containers!");
	    return;
	}

	final WaterSource source = WaterSource.find(gui);
	if(source == null) {
	    gui.error("You must stand next to a barrel, cistern, well or fresh water to fill containers!");
	    return;
	}

	final List<InvHelper.ContainedItem> containers = InvHelper.waterContainers(gui);
	if(containers.isEmpty()) {
	    gui.error("No water containers found in hands, belt, pouches or inventory!");
	    return;
	}

	Bot.execute((t, bot) -> {
	    Refill refill = new Refill(bot, source);

	    /* Read every container up front: taking one destroys and recreates
	     * its widget, so anything asked afterwards is about a dead item. */
	    List<Candidate> empty = new ArrayList<>(), partial = new ArrayList<>();
	    for (InvHelper.ContainedItem c : containers) {
		if(c.itemDisposed() || c.containerDisposed()) {continue;}
		if(!InvHelper.awaitInfo(c.item, INFO_TIMEOUT)) {continue;}
		if(InvHelper.isEmpty(c.item)) {
		    empty.add(new Candidate(c, -1, false));
		} else if(InvHelper.holdsWater(c.item)) {
		    partial.add(new Candidate(c, InvHelper.contentQuality(c.item), InvHelper.isFull(c.item)));
		} else {
		    //someone's tea is not ours to pour out
		    refill.skipped++;
		}
	    }

	    /* Empty ones first: they need no decision, and the first one filled
	     * tells us what the source is worth when the object itself has
	     * never been inspected, which is what the rest compares against. */
	    for (Candidate cand : empty) {
		if(!refill.fill(cand.c, true)) {return;}
	    }

	    for (Candidate cand : partial) {
		boolean worse = refill.srcq >= 0 && cand.q >= 0 && cand.q < refill.srcq;
		if(!worse && cand.full) {continue;}
		if(worse && !refill.empty(cand.c)) {return;}
		//a top-up mixes old water in, so it says nothing about the source
		if(!refill.fill(cand.c, worse)) {return;}
	    }

	    gui.msg(refill.report(), GameUI.MsgType.INFO);
	}).start(gui.ui, true);
    }

    private static final long INFO_TIMEOUT = 2000;
    private static final long FILL_WAIT = 1500;
    private static final long POLL = 50;
    private static final long SETTLE = 250;
    private static final long QUALITY_WAIT = 1500;
    private static final long HAND_WAIT = 3000;
    private static final int FILL_TRIES = 3;

    private static class Candidate {
	final InvHelper.ContainedItem c;
	final double q;
	final boolean full;

	Candidate(InvHelper.ContainedItem c, double q, boolean full) {
	    this.c = c;
	    this.q = q;
	    this.full = full;
	}
    }

    private static class Refill {
	private final Bot bot;
	private final GameUI gui;
	private final WaterSource source;
	double srcq;
	int filled, emptied, skipped;

	Refill(Bot bot, WaterSource source) {
	    this.bot = bot;
	    this.gui = bot.gui();
	    this.source = source;
	    this.srcq = source.quality();
	}

	/**Fills one container. {@code probe} says the container started out
	 * empty, so what ends up in it is pure source water and worth reading
	 * the quality off when the source itself never reported one.*/
	boolean fill(InvHelper.ContainedItem c, boolean probe) throws InterruptedException {
	    c.take();
	    if(!BotUtil.awaitCursor(gui, true, HAND_WAIT)) {
		bot.cancel("Could not pick up a container");
		return false;
	    }
	    /* Everything below reads off the cursor: putting the container back
	     * replaces its widget, leaving nothing to ask afterwards. */
	    for (int i = 0; i < FILL_TRIES; i++) {
		double before = settledLevel();
		/* Unknown, or already full - either way stop poking it. Using a
		 * source on a container that is already full can empty it. */
		if(before < 0 || before >= 1) {break;}
		source.use(gui);
		bot.checkCancelled();
		double after = settleLevel(before);
		if(after >= 1 || after <= before) {break;} //full, or nothing more to give
	    }
	    if(probe && srcq < 0) {srcq = awaitQuality(QUALITY_WAIT);}
	    c.putBack();
	    if(!BotUtil.awaitCursor(gui, false, HAND_WAIT)) {
		bot.cancel("Could not put a container back");
		return false;
	    }
	    filled++;
	    bot.checkCancelled();
	    return true;
	}

	boolean empty(InvHelper.ContainedItem c) {
	    String name = ClientUtils.prettyResName(c.item.item.resname());
	    if(!BotUtil.chooseFlower(new ItemTarget(c.item), "Empty")) {
		bot.cancel(String.format("Could not empty %s", name));
		return false;
	    }
	    long deadline = System.currentTimeMillis() + INFO_TIMEOUT;
	    while (System.currentTimeMillis() < deadline) {
		if(c.itemDisposed()) {break;}
		if(InvHelper.isEmpty(c.item)) {
		    emptied++;
		    return true;
		}
		BotUtil.pause(50);
	    }
	    bot.cancel(String.format("Could not empty %s", name));
	    return false;
	}

	String report() {
	    if(filled == 0) {
		return skipped > 0
		    ? String.format("Nothing to fill - %d container(s) hold something other than water.", skipped)
		    : "Nothing to fill - your water containers are already full.";
	    }
	    StringBuilder sb = new StringBuilder(String.format("Filled %d container(s)", filled));
	    if(emptied > 0) {sb.append(String.format(", dumped %d of worse water", emptied));}
	    if(skipped > 0) {sb.append(String.format(", left %d holding something else alone", skipped));}
	    if(srcq < 0) {sb.append(" (source quality unknown, so nothing was dumped)");}
	    return sb.append('.').toString();
	}

	private GItem held() {
	    GameUI.DraggedItem drag = gui.hand();
	    return drag != null ? drag.item : null;
	}

	/**How full the container on the cursor is, 0..1, or -1 while unknown.*/
	private double heldLevel() {
	    GItem item = held();
	    if(item == null) {return -1;}
	    try {
		Level level = ItemInfo.find(Level.class, item.info());
		if(level == null) {return 0;} //no level meter at all means empty
		return level.max > 0 ? level.cur / level.max : 1;
	    } catch (Loading ignored) {}
	    return -1;
	}

	/**Level once the tooltip has actually arrived. A container just taken
	 * onto the cursor reads -1 for a moment, and treating that as a real
	 * level made the caller fire a second fill at one already filling.*/
	private double settledLevel() {
	    long deadline = System.currentTimeMillis() + INFO_TIMEOUT;
	    while (System.currentTimeMillis() < deadline) {
		double l = heldLevel();
		if(l >= 0) {return l;}
		BotUtil.pause(POLL);
	    }
	    return -1;
	}

	/**Waits for the level to reach full or stop moving. Returning on the
	 * first change instead catches a partial reading part way through the
	 * fill and leaves the container short.*/
	private double settleLevel(double before) {
	    long deadline = System.currentTimeMillis() + FILL_WAIT;
	    double last = before;
	    long still = 0;
	    while (System.currentTimeMillis() < deadline) {
		BotUtil.pause(POLL);
		double now = heldLevel();
		if(now < 0) {continue;}
		if(now >= 1) {return now;}
		if(now != last) {
		    last = now;
		    still = 0;
		} else if((still += POLL) >= SETTLE) {
		    return last;
		}
	    }
	    return last;
	}

	/**Quality of what we just drew. The content tooltip arrives a beat after
	 * the level does, so give it a moment rather than reading once and
	 * reporting the source as unknown.*/
	private double awaitQuality(long timeout) {
	    long deadline = System.currentTimeMillis() + timeout;
	    while (System.currentTimeMillis() < deadline) {
		double q = InvHelper.contentQuality(held());
		if(q >= 0) {return q;}
		BotUtil.pause(50);
	    }
	    return -1;
	}
    }

    /**Anything the game lets you fill a container from where you stand.*/
    private static class WaterSource {
	//holds fresh water but carries no content overlay to tag it with
	private static final String[] STRUCTURES = {
	    "gfx/terobjs/cistern",
	    "gfx/terobjs/well",
	    "gfx/terobjs/bellfountain",
	    "gfx/terobjs/wonders/wellspring",
	};
	private static final double REACH = 32;

	private final Gob gob;
	private final Coord2d tile;

	private WaterSource(Gob gob, Coord2d tile) {
	    this.gob = gob;
	    this.tile = tile;
	}

	static WaterSource find(GameUI gui) {
	    List<ITarget> objs = getNearest(gui, 1, REACH,
		gob -> gob.is(GobTag.HAS_WATER) || GobTag.ofType(gob.resid(), STRUCTURES));
	    if(!objs.isEmpty()) {
		Gob gob = Targets.gob(objs.get(0));
		if(gob != null) {return new WaterSource(gob, null);}
	    }
	    if(MapHelper.isPlayerOnFreshWaterTile(gui)) {
		return new WaterSource(null, gui.map.player().rc);
	    }
	    Coord2d nearby = MapHelper.nearbyWaterTile(gui);
	    return nearby != null ? new WaterSource(null, nearby) : null;
	}

	/**Quality of the water on offer, or -1 when there is no way to know -
	 * an object only reports it once inspected, and tiles never do.*/
	double quality() {
	    return (gob != null && gob.info.q() > 0) ? gob.info.q() : -1;
	}

	void use(GameUI gui) {
	    if(gob != null) {
		gob.itemact(UI.MOD_META);
	    } else {
		gui.map.wdgmsg("itemact", Coord.z, tile.floor(OCache.posres), 0);
	    }
	}
    }

    /**Fires a ranged weapon at the target we are already fighting, or failing
     * that at whatever is nearest the cursor. "Attack!" only aggroes; the shot
     * is its own Shoot! action, which the server grants while a ranged weapon
     * is in hand. Equipping, triggering it and clicking the target are all done
     * in one press.*/
    public static void shootAtTarget(GameUI gui) {
	if(Equip.ranged(gui) == null) {
	    gui.error("No bow, sling or throwing weapon in your hands or belt");
	    return;
	}

	Gob current = currentOpponent(gui);
	if(current != null) {
	    shoot(gui, current);
	    return;
	}

	/* Nothing selected, so pick something. The hit test cancels its future
	 * outright when the pointer is not over the map - which is always the
	 * case when this runs from a click on its own button rather than from a
	 * hotkey - so handle() rather than thenAccept(), or it silently does
	 * nothing at all. */
	PositionHelper.mapPosOfMouse(gui).handle((mc, ex) -> {
	    List<ITarget> targets = (mc != null)
		? getNearestToPoint(gui, 1, mc, CURSOR_RANGE, SHOOTABLE, GobHelper::isNotFriendlySteed)
		/* Pointer is off the map. Re-engage someone we are already
		 * fighting, but don't go picking a fight on our own. */
		: getNearest(gui, 1, ENGAGED_RANGE, gobIs(GobTag.IN_COMBAT), GobHelper::isNotFriendlySteed);
	    if(targets.isEmpty()) {
		gui.error(mc != null
		    ? "No target to shoot at"
		    : "No target to shoot at - point at one, or bind this to a key");
		return null;
	    }
	    Gob gob = Targets.gob(targets.get(0));
	    if(gob != null) {shoot(gui, gob);}
	    return null;
	});
    }

    private static final Predicate<Gob> SHOOTABLE = gobIsAny(GobTag.AGGRO_TARGET, GobTag.IN_COMBAT);
    private static final double CURSOR_RANGE = 33;
    private static final double ENGAGED_RANGE = 165;

    /**Granted as a menu action while a ranged weapon is in hand - not a combat
     * deck move, so it is used like "Attack!": trigger it, then click who to
     * hit.*/
    private static final String SHOOT_ACTION = "paginae/atk/ashoot";
    private static final long DRAW_WAIT = 120;
    private static final long GRANT_WAIT = 2000;
    private static final long CLICK_WAIT = 65;

    private static void shoot(GameUI gui, Gob target) {
	/* One bot start to finish: equipping is a bot of its own in Equip's
	 * actions, and starting a second one here would cancel the first. */
	Bot.execute((t, bot) -> {
	    boolean drawn = Equip.rangedInHand(gui) != null;
	    if(!Equip.readyRanged(gui, bot)) {return;}
	    if(!drawn) {
		//the server only grants Shoot! once the weapon is really in hand
		BotUtil.pause(DRAW_WAIT);
		bot.checkCancelled();
	    }

	    //the grant follows the equip, so give it a moment to turn up
	    await(bot, GRANT_WAIT, () -> gui.menu.findPagina(SHOOT_ACTION) != null);
	    MenuGrid.Pagina shoot = gui.menu.findPagina(SHOOT_ACTION);
	    if(shoot == null) {
		bot.cancel("No Shoot! action - is a bow, sling or throwing weapon really in your hands?");
		return;
	    }

	    shoot.button().use();
	    target.click(1, 0);
	    BotUtil.pause(CLICK_WAIT);
	    //drop out of the targeting cursor the shoot action leaves us in
	    BotUtil.rclick(gui);
	    gui.pathQueue.clear();
	}).start(gui.ui, true);
    }

    private static boolean await(Bot bot, long timeout, BooleanSupplier done) throws InterruptedException {
	long deadline = System.currentTimeMillis() + timeout;
	while (System.currentTimeMillis() < deadline) {
	    if(done.getAsBoolean()) {return true;}
	    BotUtil.pause(50);
	    bot.checkCancelled();
	}
	return done.getAsBoolean();
    }

    private static Gob currentOpponent(GameUI gui) {
	Fightview fv = gui.fv;
	if(fv == null) {return null;}
	Fightview.Relation cur = fv.current;
	if(cur == null) {return null;}
	Gob gob = gui.ui.sess.glob.oc.getgob(cur.gobid);
	if(gob == null || gob.anyOf(GobTag.DEAD, GobTag.KO)) {return null;}
	return gob;
    }

    /**Plain clover first - a four-leaf one is worth far too much to feed to an
     * animal while an ordinary one is sitting two slots over.*/
    private static final String[][] CLOVERS = {{"/herbs/clover"}, {"/herbs/fourleafclover"}};

    /**Animals that will take a clover, matched the way the rest of GobTag does
     * it - on a folder or name fragment. Resource ids are not one shape: some
     * animals report bare ("gfx/kritter/horse/mare"), composited ones report
     * "base[variant]", and shearable ones swap to a "-fleece" model. Anything
     * stricter than a fragment match breaks on one of those. Wild only where a
     * domestic counterpart exists that a clover does nothing for.*/
    private static final String[] CLOVER_EATERS = {
	"gfx/kritter/horse/",
	"gfx/kritter/cattle/aurochs",
	"gfx/kritter/sheep/mouflon",
	"gfx/kritter/goat/wildgoat",
	"gfx/kritter/reindeer/",
    };
    /**Corpses, skeletons, hides and butchering objects sit in the same folders
     * under the same names, and the tags don't tell them apart either.*/
    private static final String[] NOT_ALIVE = {
	"skeleton", "butcher", "hide", "-blood", "icon", "dormant", "meat",
    };
    private static final double FEED_RANGE = 33;

    public static void feedClover(GameUI gui) {
	if(gui.hand() != null || gui.cursor != null) {
	    gui.error("You must have empty cursor to feed an animal!");
	    return;
	}

	List<ITarget> animals = getNearest(gui, 1, FEED_RANGE,
	    Actions::eatsClover, gob -> !gob.anyOf(GobTag.DEAD, GobTag.KO));
	if(animals.isEmpty()) {
	    gui.error("No animal to feed nearby" + nearbyKritters(gui));
	    return;
	}
	if(!findClover(gui).isPresent()) {
	    gui.error("No clovers found in the inventory");
	    return;
	}

	Bot.process(animals).actions((target, bot) -> {
	    Optional<WItem> clover = findClover(gui);
	    if(!clover.isPresent()) {
		bot.cancel("No clovers found in the inventory");
		return;
	    }
	    clover.get().take();
	    if(!BotUtil.awaitCursor(gui, true, HAND_WAIT)) {
		bot.cancel("Could not pick up the clover");
		return;
	    }
	    Gob animal = Targets.gob(target);
	    if(animal != null) {animal.itemact(0);}
	}).start(gui.ui, true);
    }

    private static boolean eatsClover(Gob gob) {
	String resid = gob.resid();
	return resid != null
	    && GobTag.ofType(resid, CLOVER_EATERS)
	    && !GobTag.ofType(resid, NOT_ALIVE);
    }

    /**Names the creatures actually standing around, so a miss says why rather
     * than leaving us guessing at the resource id.*/
    private static String nearbyKritters(GameUI gui) {
	try {
	    String found = gui.ui.sess.glob.oc.stream()
		.filter(g -> PositionHelper.distanceToPlayer(g) <= FEED_RANGE)
		.map(Gob::resid)
		.filter(id -> id != null && id.startsWith("gfx/kritter/"))
		.distinct()
		.limit(4)
		.collect(Collectors.joining(", "));
	    return found.isEmpty() ? "" : " (saw: " + found + ")";
	} catch (Exception e) {
	    return "";
	}
    }

    private static Optional<WItem> findClover(GameUI gui) {
	Collection<Supplier<List<WItem>>> everywhere =
	    Arrays.asList(unstacked(INVENTORY(gui)), unstacked(BELT(gui)), unstacked(POUCH_CONTENTS(gui)));
	for (String[] kind : CLOVERS) {
	    Optional<WItem> found = findFirstMatching(InvHelper.ofType(kind), everywhere);
	    if(found.isPresent()) {return found;}
	}
	return Optional.empty();
    }

    public static void selectFlower(GameUI gui, long gobid, String option) {
	List<ITarget> targets = gui.ui.sess.glob.oc.stream()
	    .filter(gob -> gob.id == gobid)
	    .map(GobTarget::new)
	    .collect(Collectors.toList());
	
	selectFlower(gui, option, targets);
    }
    
    public static void selectFlowerOnItems(GameUI gui, String option, List<WItem> items) {
	List<ITarget> targets = items.stream()
	    .map(ItemTarget::new)
	    .collect(Collectors.toList());
	
	selectFlower(gui, option, targets);
    }
    
    public static void selectFlower(GameUI gui, String option, List<ITarget> targets) {
	Bot.process(targets)
	    .actions(ITarget::rclick, BotUtil.selectFlower(option))
	    .start(gui.ui);
    }
    
    public static void drink(GameUI gui) {
	Collection<Supplier<List<WItem>>> everywhere = Arrays.asList(HANDS(gui), POUCHES(gui), INVENTORY(gui), BELT(gui));
	ClientUtils.chainOptionals(
	    () -> findFirstMatching(HAS_TEA, everywhere),
	    () -> findFirstMatching(HAS_WATER, everywhere)
	).ifPresent(Actions::drink);
    }
    
    public static void drink(WItem item) {
	Bot.process(Targets.of(item))
	    .actions(ITarget::rclick, BotUtil.selectFlower("Drink"))
	    .start(item.ui, true);
    }

    public static void craftCount(Makewindow make, int count) {
	Bot.execute((target, bot) -> {
	    int remaining = count;
	    while (remaining > 0) {
		if(make.disposed()) {bot.cancel();}
		make.wdgmsg("make", 0);
		if(!BotUtil.waitProgress(bot, 1000, 60000)) {bot.cancel();}
		remaining--;
	    }
	}).start(make.ui, true);
    }

    public static void mountClosestHorse(GameUI gui) {
	List<ITarget> targets = getGobs(gui, 1, PositionHelper.byDistanceToPlayer,
	    gob -> gob.anyOf(GobTag.MARE, GobTag.STALLION)
		&& !gob.anyOf(GobTag.DEAD, GobTag.KO)
		&& gob.occupants.isEmpty());

	Bot.process(targets).actions(
	    (target, bot) -> {
		Gob gob = ((GobTarget) target).gob;

		if(PositionHelper.distanceToPlayer(gob) < 20) {return;}
		
		Coord mc = gob.rc.floor(OCache.posres);
		bot.ui.gui.menu.wdgmsg("act", "pose", "whistle", 0, mc, 0, gob.id, mc, 0, -1);

		//wait for horse to be close
		long timeout = 3000;
		while (timeout > 0 && !gob.disposed() && PositionHelper.distanceToPlayer(gob) > 15.0) {
		    BotUtil.pause(20);
		    timeout -= 20;
		}
	    },
	    ITarget::rclick,
	    BotUtil.selectFlower("Giddyup!")
	).start(gui.ui, true);
    }
    
    public static void aggroOnePVE(GameUI gui) {aggroOne(gui, false);}
    
    public static void aggroOnePVP(GameUI gui) {aggroOne(gui, true);}
    
    static void aggroOne(GameUI gui, boolean pvp) {
	final Predicate<Gob> filter = pvp
	    ? gobIs(GobTag.PLAYER)
	    : gobIsNot(GobTag.PLAYER);
	
	PositionHelper.mapPosOfMouse(gui)
	    .thenAccept(mc -> aggro(gui, getNearestToPoint(gui, 1, mc, 33,
		gobIsAny(GobTag.AGGRO_TARGET, GobTag.IN_COMBAT), filter, GobHelper::isNotFriendlySteed)));
    }
    
    public static void aggroAll(GameUI gui) {
	aggro(gui, getNearest(gui, Integer.MAX_VALUE, 165, gobIs(GobTag.PLAYER), gobIs(GobTag.AGGRO_TARGET), GobHelper::isNotFriendlySteed));
    }

    public static void reAggroKritter(GameUI gui, long gobId) {
	Gob target = gui.map.glob.oc.getgob(gobId);
	if(target == null || target.anyOf(GobTag.KO, GobTag.DEAD)) {return;}
	if(PositionHelper.distanceToPlayer(target) > 200) {return;}
	String resid = target.resid();
	if(resid == null || !resid.contains("gfx/kritter/")) {return;}
	aggro(gui, Targets.of(target));
    }
    
    static void aggro(GameUI gui, List<ITarget> targets) {
	if(targets.isEmpty()) {
	    gui.error("No targets to aggro");
	    return;
	}
	Bot.process(targets)
	    .setup((t, b) -> gui.menu.paginafor("paginae/act/atk").button().use())
	    .actions(
		(target, bot) -> target.click(1, 0),
		BotUtil.doWait(65)//TODO: wait for relations change?
	    )
	    .cleanup((t, b) -> BotUtil.rclick(gui), ((t, b) -> gui.pathQueue.clear()))
	    .highlight(false)
	    .start(gui.ui, true);
    }
    
    private static Bot.BotAction fuelWith(GameUI gui, String fuel, int count) {
	return (target, bot) -> {
	    Supplier<List<WItem>> inventory = unstacked(INVENTORY(gui));
	    float has = countItems(fuel, inventory);
	    if(has < count) {
		bot.cancel(String.format("Not enough '%s' in inventory: found %d, need: %d", fuel, (int) has, count));
		return;
	    }
	    for (int i = 0; i < count; i++) {
		Optional<WItem> w = findFirstItem(fuel, inventory);
		if(!w.isPresent()) {
		    bot.cancel("no fuel in inventory");
		    return;
		}
		w.get().take();
		if(!BotUtil.waitHeld(gui, fuel)) {
		    bot.cancel("no fuel on cursor");
		    return;
		}
		target.interact();
		if(!BotUtil.waitHeld(gui, null)) {
		    bot.cancel("cursor is not empty");
		    return;
		}
	    }
	};
    }
}
