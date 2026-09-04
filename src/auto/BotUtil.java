package auto;

import haven.*;
import haven.rx.Reactor;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

public class BotUtil {
    private static final Object waiter = new Object();
    
    static boolean isHeld(GameUI gui, String what) throws Loading {
	GameUI.DraggedItem drag = gui.hand();
	if(drag == null && what == null) {
	    return true;
	}
	if(drag != null && what != null) {
	    return drag.item.is2(what);
	}
	return false;
    }
    
    static boolean waitHeld(GameUI gui, String what) {
	if(Boolean.TRUE.equals(doWaitLoad(() -> isHeld(gui, what)))) {
	    return true;
	}
	if(waitHeldChanged(gui)) {
	    return Boolean.TRUE.equals(doWaitLoad(() -> isHeld(gui, what)));
	}
	return false;
    }
    
    static final Bot.BotAction WaitHeldChanged = (t, b) -> {
	boolean result = waitHeldChanged(b.gui());
	if(!result) {b.cancel();}
    };
    
    static boolean await(long timeout, java.util.function.BooleanSupplier done) {
	long deadline = System.currentTimeMillis() + timeout;
	while (System.currentTimeMillis() < deadline) {
	    if(done.getAsBoolean()) {return true;}
	    pause(30);
	}
	return done.getAsBoolean();
    }

    /**Waits until the cursor is, or isn't, holding something. {@link
     * #waitHeldChanged} returns true when it simply times out, so on its own it
     * can't tell a take that failed from one that was slow.*/
    static boolean awaitCursor(GameUI gui, boolean held, long timeout) {
	long deadline = System.currentTimeMillis() + timeout;
	while (System.currentTimeMillis() < deadline) {
	    if((gui.hand() != null) == held) {return true;}
	    pause(30);
	}
	return false;
    }

    static boolean waitHeldChanged(GameUI gui) {
	boolean result = true;
	try {
	    synchronized (gui.heldNotifier) {
		gui.heldNotifier.wait(5000);
	    }
	} catch (InterruptedException e) {
	    result = false;
	}
	return result;
    }
    
    /**returns true if wait was successful*/
    static boolean waitProgress(Bot bot, long startTimeout, long finishTimeout) throws InterruptedException {
	GameUI gui = bot.ui.gui;
	long wait = startTimeout;
	while (gui.prog == null) {
	    wait -= 10;
	    pause(10);
	    if(wait < 0) {return false;}
	    bot.checkCancelled();
	}
	wait = finishTimeout;
	while (gui.prog != null) {
	    wait -= 10;
	    pause(10);
	    if(wait < 0) {return false;}
	    bot.checkCancelled();
	}
	return true;
    }
    
    private static <T> T doWaitLoad(Supplier<T> action) {
	T result = null;
	boolean ready = false;
	while (!ready) {
	    try {
		result = action.get();
		ready = true;
	    } catch (Loading e) {
		pause(100);
	    }
	}
	return result;
    }
    
    static Bot.BotAction doWait(long ms) {
	return (t, b) -> pause(ms);
    }
    
    static void pause(long ms) {
	synchronized (waiter) {
	    try {
		waiter.wait(ms);
	    } catch (InterruptedException ignore) {
	    }
	}
    }
    
    private static void unpause() {
	synchronized (waiter) { waiter.notifyAll(); }
    }
    
    public static boolean isOnRadar(Gob gob) {
	if(!CFG.AUTO_PICK_ONLY_RADAR.get()) {return true;}
	Boolean onRadar = gob.isOnRadar();
	return onRadar == null || onRadar;
    }
    
    public static void rclick(GameUI gui) {
	click(3, gui);
    }
    
    public static void click(int btn, GameUI gui) {
	gui.map.wdgmsg("click", Coord.z, gui.map.player().rc.floor(OCache.posres), btn, 0);
    }
    
    /**Right-clicks the target and takes one option out of the flower menu it
     * opens. Unlike {@link #selectFlower} this reports whether the option was
     * actually on offer, and closes the menu again when it wasn't instead of
     * leaving it hanging in the player's face.*/
    static boolean chooseFlower(ITarget target, String option) {
	if(!target.hasMenu()) {return false;}
	final AtomicReference<FlowerMenu> opened = new AtomicReference<>();
	FlowerMenu.lastTarget(target);
	Reactor.FLOWER.first().subscribe(flowerMenu -> {
	    opened.set(flowerMenu);
	    if(Arrays.asList(flowerMenu.options).contains(option)) {
		Reactor.FLOWER_CHOICE.first().subscribe(choice -> unpause());
		flowerMenu.forceChoose(option);
	    } else {
		unpause();
	    }
	});
	target.rclick();
	pause(5000);
	FlowerMenu menu = opened.get();
	if(menu == null) {return false;}
	if(Arrays.asList(menu.options).contains(option)) {return true;}
	dismiss(menu);
	return false;
    }

    /**Closes a menu we opened but found nothing to pick in, so it isn't left
     * hanging in the player's face. Reactor hands the menu over from inside its
     * constructor, so wait for it to actually be attached first.*/
    private static void dismiss(FlowerMenu menu) {
	for (int i = 0; i < 50 && menu.ui == null; i++) {
	    pause(20);
	}
	try {
	    if(menu.ui != null && !menu.disposed()) {menu.choose(-1);}
	} catch (Exception ignored) {}
    }

    static Bot.BotAction selectFlower(String... options) {
	return (target, bot) -> {
	    if(target.hasMenu()) {
		FlowerMenu.lastTarget(target);
		Reactor.FLOWER.first().subscribe(flowerMenu -> {
		    Reactor.FLOWER_CHOICE.first().subscribe(choice -> unpause());
		    flowerMenu.forceChoose(options);
		});
		pause(5000);
	    }
	};
    }
    
}
