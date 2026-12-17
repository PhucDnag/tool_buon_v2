package autotrade;

/** Server-independent coordinator. A port must acknowledge mutations from server events. */
public final class TradeEngine {
    public static final int STOP=0, TO_MARKET=1, STOCK=2, SUMMON=3, BUY=4,
        TO_SELL=5, SELL=6, WAIT_SALE=7, RECALL=8, BACKOFF=9, RECOVER=10,
        REPLACE=11, WAIT_REPLACE=12, WAIT_RECALL=13, PAUSED=14, WAIT_BUY=15, WAIT_NEW=16, RESYNC=17;
    public interface Port {
        boolean ready();
        void stopMovement();
        void goMarket(int index);
        void goSeller();
        void queryStock(int market, int request);
        void summon(int animal);
        void buy(int gem);
        void sell();
        void recall();
        void recoverPreviousMap();
        void followAnimal();
        void resurrect();
        void resurrectVillage();
        void resetLostTrip();
        boolean hasLostTrip();
        void notifyUser(String text);
    }
    public static final class View {
        public boolean connected=true, dead, animal, atSeller, animalMissing, hasReviveItem;
        public int animalId=-1, market=-1, cargo=-1, hp, maxHp, distance;
        public boolean full, gemDrops, inRecoveryMap, portalCrossingGrace;
        public long cargoRevision;
    }
    private final Port port;
    private final TradeConfig config;
    private final java.util.Random random = new java.util.Random();
    public int state=STOP, market, gem;
    public String status="Đã tắt";
    private int selectedGem, emptyMask, depletedGemsMask, request, pauseState, recoverState, replaceState, previousCargo, buyAttempts;
    private long pickupUntil, due, deadline, stockAt, lastNotice, deathAt, buyRevision, pausedAt, recoverMapArrival;
    private long replaceCooldown;
    private int replaceCooldownAnimalId=-1;
    private TradeStock stock;
    private boolean returnToMarketAfterRecall, awaitingStock, deathSent, disconnected;
    private boolean waitAtFirstMarket;
    private int saleAttempts, spotReviveAttempts;
    private long sellerArriveAt;
    private long escortAbsentAt=-1;
    private int retryState;
    private long syncRevision;
    private boolean replacementCreatesAnimal;
    private boolean summonRetryPending;
    private int summonRejections;

    public TradeEngine(TradeConfig c, Port p) { config=c; port=p; }
    public boolean start(long now) {
        escortAbsentAt=-1;
        replacementCreatesAnimal=false;
        summonRetryPending=false; summonRejections=0;
        recoverState=0; replaceState=0; buyAttempts=0; replaceCooldown=0; replaceCooldownAnimalId=-1; pickupUntil=0; recoverMapArrival=0;
        if (!port.ready()) { status="Chưa xác minh giao thức máy chủ"; return false; }
        market=config.market; gem=config.gem; selectedGem=config.gem; emptyMask=0; depletedGemsMask=0; stock=null;
        returnToMarketAfterRecall=false; state=TO_MARKET; due=now; deadline=0; deathAt=0; deathSent=false;
        awaitingStock=false; disconnected=false; waitAtFirstMarket=false; saleAttempts=0; spotReviveAttempts=0; sellerArriveAt=0; status="Đến bãi mua"; return true;
    }
    public void resumeRecovery(long now) {
        market=config.market; gem=config.gem; selectedGem=config.gem; emptyMask=0; depletedGemsMask=0; stock=null;
        returnToMarketAfterRecall=false; recoverState=TO_SELL; state=RECOVER;
        deadline=now+180000; recoverMapArrival=0; due=now; deathAt=0; deathSent=false;
        awaitingStock=false; disconnected=false; waitAtFirstMarket=false; saleAttempts=0; sellerArriveAt=0;
        status="Đang về map dắt tiếp thú";
    }
    /** Resume only a purchase session paused on the same animal and buying map. */
    public void resumePurchases(View view,long now) {
        if (state!=TO_MARKET || !view.animal || view.market!=market || view.full) return;
        depletedGemsMask=0; state=STOCK; buyAttempts=0; due=now;
        requestStock(now);
    }
    public void resumeEscort(long now) {
        if (state!=TO_MARKET) return;
        state=TO_SELL; due=now; stock=null; awaitingStock=false; sellerArriveAt=0;
        status="Tiếp tục dắt thú về bán";
    }
    /** The replacement item can remove and create the animal in one server update. */
    public void onReplacementObserved(long now) {
        if (state!=WAIT_REPLACE) return;
        state=WAIT_NEW; deadline=now+40000; pickupUntil=now+4000; due=now;
    }
    public void onReplacementCreatesAnimal() {
        if (state==WAIT_REPLACE) replacementCreatesAnimal=true;
    }
    /** A server rejection permits a retry; a silent/delayed spawn does not. */
    public boolean onAnimalUseRejected(View view,long now) {
        if (view.animal || (state!=SUMMON && state!=WAIT_NEW && state!=WAIT_REPLACE)) return false;
        if (state==WAIT_REPLACE) {
            state=WAIT_NEW; replacementCreatesAnimal=false;
        }
        if (summonRejections<2) {
            summonRejections++; summonRetryPending=true; due=now+1500;
            deadline=now+40000; pickupUntil=now+4000;
            status="Máy chủ báo chưa có thú; dùng lại vật phẩm để thả thú";
        } else {
            summonRetryPending=false;
            status="Máy chủ từ chối thả thú; giữ chuyến và hàng để kiểm tra";
        }
        return true;
    }
    /** Death plus dropped cargo is evidence to replace, not search for a living animal. */
    public boolean onAnimalDiedWithCargo(long now) {
        if (state!=TO_SELL && state!=BUY && state!=WAIT_BUY && state!=STOCK && state!=RECOVER) return false;
        replaceState=(state==BUY || state==WAIT_BUY || state==STOCK) ? TO_MARKET : TO_SELL;
        state=WAIT_NEW; summonRetryPending=true; summonRejections=0;
        deadline=now+40000; pickupUntil=now+4000; due=now;
        stock=null; awaitingStock=false; port.stopMovement();
        return true;
    }
    private void recoveryTimeout(View view,long now) {
        // Last-known cargo must not renew the search forever when no animal
        // has been found within the recovery budget.
        port.stopMovement(); port.resetLostTrip();
        view.cargo=0; view.full=false; view.animalMissing=false;
        state=TO_MARKET; stock=null; awaitingStock=false; emptyMask=0; depletedGemsMask=0; due=now+1000;
        recoverState=0; recoverMapArrival=0; escortAbsentAt=-1;
        replaceCooldown=0; replaceCooldownAnimalId=-1;
        waitAtFirstMarket=false; buyAttempts=0; saleAttempts=0;
        status="Hết thời gian tìm thú; về bãi mua chuyến mới";
    }
    public void stop() { state=STOP; awaitingStock=false; stock=null; port.stopMovement(); status="Đã tắt"; }
    public int stockRequest() { return request; }
    /** A real menu/shop/confirmation response is progress, not a completed purchase. */
    public void onActionProgress(long now) {
        if (state==WAIT_SALE) {
            deadline=now+Math.min(4000,config.saleTimeoutMs);
            return;
        }
        if (state==SUMMON || state==WAIT_BUY
                || state==WAIT_RECALL || state==WAIT_REPLACE) deadline=now+15000;
    }
    public void onStock(int sourceMarket, int requestId, String text, long now) {
        if (!awaitingStock || sourceMarket!=market || requestId!=request) return;
        TradeStock parsed=TradeStock.parse(text);
        for (int i=0;i<3;i++) {
            if ((depletedGemsMask & (1<<i)) != 0) parsed.count[i] = 0;
        }
        if (parsed.exclusiveList && parsed.choose(config.gem)<0) {
            for (int i=0;i<3;i++) if (parsed.count[i]<0) parsed.count[i] = 0;
        }
        if (parsed.choose(config.gem)<0 && !parsed.exhausted(config.gem)) return;
        stock=parsed; selectedGem=config.gem; stockAt=now; awaitingStock=false;
    }
    /** Call after a sale acknowledgement or confirmed animal removal at the seller. */
    public void onSaleConfirmed(boolean completed, long now) {
        if (state!=WAIT_SALE || !completed) return;
        saleAttempts=0; depletedGemsMask=0;
        if (waitAtFirstMarket) { nextMarket(now); return; }
        state=TO_MARKET; due=now; stock=null; emptyMask=0; status="Đã bán; quay lại bãi mua";
    }
    public void onOutOfStock(View view, long now) {
        if (state!=BUY && state!=WAIT_BUY) return;
        // Mark this gem depleted at the current market so fallback moves cleanly
        // forward (Kim Cương -> Rubi -> Saphia) until the animal is full.
        if (gem>=0 && gem<3) depletedGemsMask |= (1<<gem);
        state=STOCK; buyAttempts=0; due=now;
        requestStock(now);
    }
    public void onAllGemsDepleted(View view,long now) {
        if (state!=BUY && state!=WAIT_BUY && state!=STOCK) return;
        emptyMask|=1<<market; depletedGemsMask=0;
        if (market==2 || emptyMask==7) waitAtFirstMarket=true;
        stock=null; awaitingStock=false; buyAttempts=0;
        if (view.animal && view.cargo==0) { state=RECALL; returnToMarketAfterRecall=false; }
        else if (view.animal) state=TO_SELL;
        else { nextMarket(now); return; }
        due=now;
    }
    private void resync(int next,View view,String reason,long now) {
        retryState=next; syncRevision=view.cargoRevision;
        state=RESYNC; due=now+30000; stock=null; awaitingStock=false;
        port.stopMovement(); status=reason+"; chờ đồng bộ rồi tự thử lại"; port.notifyUser(status);
    }
    public void onAnimalNotFound(View view,long now) {
        if (state==STOP || state==PAUSED || state==RESYNC) return;
        port.stopMovement(); stock=null; awaitingStock=false;
        if (view.animal) {
            resync(state==TO_SELL || state==SELL || state==WAIT_SALE ? TO_SELL : TO_MARKET,
                view,"NPC chưa nhận thấy thú; kiểm tra lại thú và hàng",now);
        } else if (port.hasLostTrip()) {
            recoverState=TO_SELL; state=RECOVER; deadline=now+180000;
            recoverMapArrival=0; due=now; status="NPC không thấy thú; quay lại tìm thú";
        } else {
            state=TO_MARKET; due=now; status="Không thấy thú; về bãi mua kiểm tra chuyến mới";
        }
    }
    private boolean finishingActiveTrip(View view) {
        if (state==TO_SELL || state==SELL || state==WAIT_SALE
                || state==REPLACE || state==WAIT_REPLACE || state==WAIT_NEW
                || state==RECALL || state==WAIT_RECALL) {
            return true;
        }
        if (state==RECOVER) {
            return recoverState==TO_SELL || recoverState==WAIT_NEW || view.cargo>0 || port.hasLostTrip();
        }
        if (state==RESYNC) {
            return view.animal && (retryState==TO_SELL || retryState==RECALL || view.cargo>0 || view.full);
        }
        return false;
    }
    private void nextMarket(long now) {
        depletedGemsMask=0;
        if (waitAtFirstMarket) {
            boolean alreadyHere=market==0;
            market=0; stock=null; awaitingStock=false;
            state=alreadyHere ? STOCK : BACKOFF;
            due=alreadyHere ? now+60000 : now;
            status="Hết hàng; về Cổng Địa Ngục chờ hàng mới";
            port.stopMovement(); return;
        }
        if (!config.rotateMarkets) {
            stock=null; awaitingStock=false; emptyMask=0;
            state=STOCK; due=now+60000;
            status="Bãi đã chọn hết hàng; chờ 60 giây rồi kiểm tra lại";
            port.stopMovement(); return;
        }
        emptyMask|=1<<market; stock=null;
        if (emptyMask==7) { market=0; state=BACKOFF; due=now; status="Cả 3 bãi hết hàng; về Cổng Địa Ngục"; }
        else { market=(market+1)%3; state=TO_MARKET; due=now; }
    }
    private void requestStock(long now) {
        awaitingStock=true; stock=null; request++;
        deadline=now+10000; port.queryStock(market,request);
    }
    public void tick(View view, long now) {
        if (state==STOP) return;
        if (!view.connected) { disconnected=true; port.stopMovement(); status="Chờ kết nối; phải đồng bộ hàng sau đăng nhập"; return; }
        if (disconnected) {
            disconnected=false; stock=null; awaitingStock=false;
            if (view.animal) {
                state=view.animal && (view.full || view.market!=market && view.cargo!=0) ? TO_SELL : TO_MARKET;
            } else if (port.hasLostTrip() || recoverState==TO_SELL || state==RECOVER || view.animalMissing) {
                recoverState=TO_SELL; state=RECOVER; deadline=now+180000; recoverMapArrival=0;
                status="Đang về map dắt tiếp thú";
            } else {
                state=TO_MARKET;
            }
            due=now;
        }
        if (state==TO_MARKET && view.animal) {
            // At the selected buying market, continue loading until the server
            // reports full or eligible stock is exhausted. Existing/unknown cargo
            // alone cannot prove full, even after a fresh application launch.
            if (view.full || view.market!=market && view.cargo!=0) { state=TO_SELL; due=now; }
        }
        if (state==PAUSED && !TradeConfig.tradingClosed(now)) {
            escortAbsentAt=-1; stock=null; awaitingStock=false; due=now;
            emptyMask=0; depletedGemsMask=0; waitAtFirstMarket=false; buyAttempts=0;
            market=config.market; gem=config.gem; selectedGem=config.gem;
            if (pauseState==RECOVER && port.hasLostTrip()) {
                state=RECOVER;
                if (deadline>0) deadline+=now-pausedAt;
                if (recoverMapArrival>0) recoverMapArrival+=now-pausedAt;
            } else if (view.animal && (view.full || (view.market!=market && view.cargo>0))) {
                state=TO_SELL; deadline=0;
            } else if (view.market==market) {
                state=STOCK; requestStock(now);
                status="16h mở buôn; kiểm tra tồn kho và mua ngay";
            } else {
                state=TO_MARKET; deadline=0;
            }
        }
        if (view.dead) {
            if (state==REPLACE || state==WAIT_REPLACE) {
                state=replaceState>0 ? replaceState : TO_SELL;
            }
            if (deathAt==0) { deathAt=now+config.reviveDelay(random); deathSent=false; spotReviveAttempts=0; port.stopMovement(); }
            if (now>=deathAt && !deathSent) {
                deathSent=true;
                if (view.hasReviveItem) { spotReviveAttempts=1; port.resurrect(); due=now+4000; }
                else { port.resurrectVillage(); due=now+3000; }
            }
            if (deathSent && now>=due) {
                if (view.hasReviveItem && spotReviveAttempts<2) {
                    spotReviveAttempts++; port.resurrect(); due=now+4000;
                } else {
                    port.resurrectVillage(); due=now+3000;
                }
            }
            if (!deathSent) {
                long leftSec=Math.max(1,(deathAt-now)/1000);
                status="Chờ hồi sinh ("+leftSec+"s)";
            } else {
                status=view.hasReviveItem && spotReviveAttempts<2 ? "Dùng vật phẩm hồi sinh tại chỗ" : "Về làng hồi sinh";
            }
            return;
        }
        if (deathAt!=0) {
            // A sale interrupted by death must recheck the animal and NPC range.
            if (state==WAIT_SALE || state==SELL) { state=TO_SELL; saleAttempts=0; }
            // Merchant requests from before death are no longer outstanding.
            if (state==BUY || state==WAIT_BUY || state==STOCK) {
                state=TO_MARKET; stock=null; awaitingStock=false; buyAttempts=0;
            }
            if (state==WAIT_NEW && !view.animal && port.hasLostTrip()) state=TO_SELL;
            if (deadline>0) deadline=Math.max(deadline,now+15000);
            due=now;
        }
        deathAt=0; deathSent=false; spotReviveAttempts=0;
        // Trading hours restrict starting new trips/purchases, not resurrection
        // or finishing an already-active escort/sale trip.
        if (TradeConfig.tradingClosed(now)) {
            if (view.animal && (view.cargo>0 || view.full)
                    && (state==TO_MARKET || state==STOCK || state==BUY || state==WAIT_BUY)) {
                state=TO_SELL; stock=null; awaitingStock=false; buyAttempts=0; due=now;
            }
            if (!finishingActiveTrip(view)) {
                boolean staging = TradeConfig.preOpenStaging(now);
                if (state!=PAUSED) {
                    pauseState=state; state=PAUSED; pausedAt=now;
                    if (!staging) port.stopMovement();
                }
                if (staging) {
                    market=config.market; gem=config.gem; selectedGem=config.gem;
                    int mIdx = (market>=0 && market<TradeConfig.MARKETS.length) ? market : 0;
                    long leftSec = Math.max(1L, (TradeConfig.millisUntilOpen(now) + 999L) / 1000L);
                    if (view.market != market) {
                        if (now >= due) { port.goMarket(market); due = now + 100; }
                        status = "Sắp 16h (" + leftSec + "s); chạy ra " + TradeConfig.MARKETS[mIdx];
                    } else {
                        status = "Đợi 16h mua ngay tại " + TradeConfig.MARKETS[mIdx] + " (" + leftSec + "s)";
                    }
                    return;
                }
                if (lastNotice==0 || now-lastNotice>=60000) { lastNotice=now; port.notifyUser("Tạm dừng buôn 10h–16h (UTC+7)"); }
                status="Chờ hết giờ cấm buôn"; return;
            }
        }
        // Escort must recover even if the adapter lost its previous-animal flag.
        // Allow a short map-loading gap, but never wait indefinitely in goSeller.
        if ((state==TO_SELL || state==SELL || state==BUY || state==WAIT_BUY) && !view.animal) {
            port.stopMovement();
            if (escortAbsentAt<0) escortAbsentAt=now;
        } else escortAbsentAt=-1;
        long escortGraceMs = view.portalCrossingGrace ? 4500L : 2000L;
        boolean escortMissing=escortAbsentAt>=0 && now-escortAbsentAt>=escortGraceMs;
        if ((view.animalMissing || escortMissing) && state!=RECOVER && state!=SUMMON && state!=WAIT_NEW && state!=WAIT_RECALL && state!=WAIT_REPLACE && state!=WAIT_SALE) {
            recoverState=state;
            if (state==SELL) recoverState=TO_SELL;
            if (state==BUY || state==WAIT_BUY || state==STOCK) { recoverState=TO_MARKET; stock=null; awaitingStock=false; }
            state=RECOVER; deadline=now+(recoverState==TO_SELL || view.cargo>0 ? 180000 : 20000); recoverMapArrival=0; due=now;
        }
        if (state==RECOVER) {
            if (view.animal) {
                port.stopMovement();
                state=recoverState; due=now;
                if (state==WAIT_NEW) { deadline=now+40000; pickupUntil=now+4000; }
            }
            else if (recoverState==TO_SELL || recoverState==WAIT_NEW || view.cargo>0) {
                if (!view.inRecoveryMap) {
                    if (now>=deadline) {
                        recoveryTimeout(view,now); return;
                    }
                    if (now>=due) { port.recoverPreviousMap(); due=now+1000; }
                    status="Đang về map tìm thú (còn "+Math.max(1,(deadline-now+999)/1000)+"s)"; return;
                } else {
                    if (recoverMapArrival==0) recoverMapArrival=now;
                    if (now-recoverMapArrival>=60000 || now>=deadline) {
                        recoveryTimeout(view,now); return;
                    }
                    if (now>=due) { port.recoverPreviousMap(); due=now+1000; }
                    status="Đang tìm thú trong map (còn "+Math.max(1,(Math.min(deadline,recoverMapArrival+60000)-now+999)/1000)+"s)"; return;
                }
            }
            else if (now>=deadline) {
                recoveryTimeout(view,now); return;
            }
            else { if (now>=due) { port.recoverPreviousMap(); due=now+1000; } status="Lùi map tìm thú (20s)"; return; }
        }
        // The map-loading grace period must not send purchases or retries
        // against an animal that has already disappeared from the live view.
        if (!view.animal && (state==BUY || state==WAIT_BUY || state==TO_SELL || state==SELL)) {
            status="Chờ tìm lại thú trước khi giao dịch";
            return;
        }
        // A confirmed empty animal must not be escorted to a seller. Do not
        // mistake unknown cargo (-1) or gems awaiting pickup for an empty trip.
        if (view.animal && view.cargo==0 && !view.full && !view.gemDrops
                && state!=WAIT_REPLACE && state!=WAIT_NEW
                && (state==TO_SELL || state==SELL || state==RECOVER || state==TO_MARKET && view.market!=market)) {
            view.full=false; returnToMarketAfterRecall=true; state=RECALL; due=now;
            port.stopMovement();
        }
        // Replace low-HP animals using their item, then wait for gem pickup.
        // Timer-only trip responses do not provide a cargo count.
        boolean onReplaceCooldown=now<replaceCooldown
                && (view.animalId==replaceCooldownAnimalId || (view.animalId<0 && replaceCooldownAnimalId<0));
        boolean canReplaceLowHp=state==BUY || state==WAIT_BUY || state==STOCK || state==TO_SELL
                || (state==TO_MARKET && (view.cargo>0 || view.full))
                || (state==RESYNC && (retryState==TO_SELL || view.cargo>0 || view.full));
        if (view.animal && view.maxHp>0 && (long)view.hp*100 < (long)view.maxHp*TradeConfig.HP[config.hpIndex]
                && !onReplaceCooldown
                && canReplaceLowHp) {
            previousCargo=view.cargo>0 ? view.cargo : (previousCargo>0 ? previousCargo : TradeConfig.MAX_CARGO[config.animal]);
            replaceState=(state==TO_SELL || (state==TO_MARKET && view.market!=market) || (state==RESYNC && retryState==TO_SELL)) ? TO_SELL : TO_MARKET;
            replacementCreatesAnimal=false;
            summonRetryPending=false; summonRejections=0;
            awaitingStock=false; stock=null; state=REPLACE; due=now; port.stopMovement();
            replaceCooldown=now+30000; replaceCooldownAnimalId=view.animalId;
        }
        // Fresh inventory resolves the ambiguity; do not keep an otherwise
        // healthy trip idle until the 30-second retry timer expires.
        if (state==RESYNC && view.cargoRevision>syncRevision && view.cargo>=0) due=now;
        if (state==WAIT_NEW && now>=deadline) due=now;
        if (now<due) return;
        if (view.animal && view.full && (state==STOCK || state==BUY || state==WAIT_BUY || state==SUMMON)) {
            state=TO_SELL; stock=null; awaitingStock=false; buyAttempts=0;
        }
        due=now+((state==BUY || state==WAIT_BUY || state==STOCK || state==SUMMON)?80:100);
        switch (state) {
            case TO_MARKET:
                int mIdx = (market>=0 && market<TradeConfig.MARKETS.length) ? market : 0;
                status="Đến "+TradeConfig.MARKETS[mIdx];
                if (view.market!=market) port.goMarket(market);
                else { state=STOCK; requestStock(now); }
                break;
            case STOCK:
                status="Kiểm tra tồn kho NPC";
                if (stock!=null && now-stockAt<=10000) {
                    gem=stock.choose(config.gem);
                    if (gem>=0) {
                        waitAtFirstMarket=false; emptyMask=0;
                        if (view.animal) {
                            state=BUY;
                        } else { state=SUMMON; deadline=now+15000; port.summon(config.animal); }
                    }
                    else if (stock.exhausted(config.gem)) onAllGemsDepleted(view,now);
                } else if (!awaitingStock || now>=deadline) requestStock(now);
                break;
            case SUMMON:
                if (view.animal) {
                    summonRetryPending=false;
                    if (view.cargo>0) state=TO_SELL; else state=BUY;
                    emptyMask=0;
                    due=now;
                }
                else if (summonRetryPending) { summonRetryPending=false; port.summon(config.animal); }
                else if (now>=deadline) resync(TO_MARKET,view,"Chưa xác nhận thả thú",now);
                break;
            case BUY:
                if (!view.full && selectedGem!=config.gem) {
                    depletedGemsMask=0;
                    state=STOCK; requestStock(now); break;
                }
                status="Mua "+TradeConfig.GEMS[gem];
                if (view.full) { state=TO_SELL; buyAttempts=0; due=now; break; }
                buyRevision=view.cargoRevision; previousCargo=view.cargo;
                port.buy(gem); state=WAIT_BUY; deadline=now+10000;
                break;
            case WAIT_BUY:
                if (view.full) { state=TO_SELL; buyAttempts=0; due=now; }
                else if (view.cargoRevision>buyRevision && view.cargo>previousCargo) {
                    int added = previousCargo>=0 ? Math.max(1, view.cargo-previousCargo) : 1;
                    buyAttempts=0; due=now;
                    if (stock!=null && gem>=0 && gem<3 && stock.count[gem]>0) {
                        stock.count[gem] = Math.max(0, stock.count[gem] - added);
                        if (stock.count[gem]==0 && !view.full) {
                            state=STOCK; requestStock(now); break;
                        }
                    }
                    state=BUY;
                }
                else if (now>=deadline) {
                    if (buyAttempts<2) {
                        buyAttempts++;
                        buyRevision=view.cargoRevision; previousCargo=view.cargo;
                        port.buy(gem); deadline=now+10000;
                        status="Chờ xác nhận mua ("+buyAttempts+"/2)";
                    } else {
                        resync(TO_MARKET,view,"Chưa xác nhận giao dịch mua",now);
                    }
                }
                break;
            case TO_SELL:
                status="Dẫn thú về Graham (Thung Lũng Kỳ Bí)";
                if (view.atSeller) state=SELL; else port.goSeller();
                break;
            case SELL:
                if (!view.atSeller) { state=TO_SELL; port.goSeller(); break; }
                saleAttempts++; port.sell(); state=WAIT_SALE; deadline=now+config.saleTimeoutMs; break;
            case WAIT_SALE:
                status="Chờ máy chủ xác nhận bán hàng (lần "+saleAttempts+"/"+config.maxSaleAttempts+")";
                if (now>=deadline) {
                    if (view.animal && (view.cargo>0 || view.full)) {
                        if (saleAttempts>=config.maxSaleAttempts) {
                            resync(TO_SELL,view,"Bán hàng chưa được xác nhận sau "+config.maxSaleAttempts+" lần",now);
                            break;
                        }
                        state=TO_SELL; due=now+1000; port.goSeller();
                        status="Bán chưa được; kéo thú buôn thử lại ("+saleAttempts+"/"+config.maxSaleAttempts+")";
                    } else if (now>=deadline+15000) resync(TO_SELL,view,"Chưa đồng bộ được thú/hàng sau khi bán",now);
                    else status="Chờ đồng bộ thú/hàng trước khi thử bán lại";
                }
                break;
            case RECALL:
                port.recall(); state=WAIT_RECALL; deadline=now+10000; break;
            case WAIT_RECALL:
                if (!view.animal) {
                    port.resetLostTrip();
                    if (returnToMarketAfterRecall) {
                        returnToMarketAfterRecall=false; state=TO_MARKET; due=now;
                        stock=null; awaitingStock=false; status="Đã hủy thú trống; về bãi mua";
                    } else nextMarket(now);
                }
                else if (now>=deadline) resync(RECALL,view,"Chưa xác nhận thu hồi thú",now);
                break;
            case REPLACE:
                port.recall(); state=WAIT_REPLACE; deadline=now+10000; break;
            case WAIT_REPLACE:
                if (!view.animal) {
                    if (!replacementCreatesAnimal) port.summon(config.animal);
                    else {
                        // The confirmation text is not a spawn acknowledgement.
                        // If the server only removed the old animal, explicitly
                        // use its item after allowing a short spawn-packet gap.
                        summonRetryPending=true; due=now+3000;
                    }
                    state=WAIT_NEW; deadline=now+40000; pickupUntil=now+4000;
                    status="Đổi thú; chờ thú mới và nhặt lại đá quý";
                } else if (now>=deadline) {
                    if (view.animal && (view.cargo>0 || view.full)) {
                        state=replaceState; due=now; replaceCooldown=now+30000; replaceCooldownAnimalId=view.animalId;
                        status="Không cất được thú; tiếp tục buôn";
                    } else resync(replaceState,view,"Chưa xác nhận được cất thú để thay",now);
                }
                break;
            case WAIT_NEW:
                status="Chờ thú mới nhặt lại đá quý";
                if (view.animal) summonRetryPending=false;
                if (summonRetryPending) {
                    summonRetryPending=false; port.summon(config.animal);
                    status="Thả thú mới để nhặt lại đá quý";
                }
                if (view.animal && (view.full || (!view.gemDrops && now>=pickupUntil && view.cargo>0))) {
                    replaceCooldown=0; replaceCooldownAnimalId=-1;
                    state=replaceState; due=now;
                    break;
                }
                if (view.gemDrops) pickupUntil=now+2000;
                if (now>=deadline) {
                    if (!view.animal) {
                        port.stopMovement(); recoverState=WAIT_NEW; state=RECOVER;
                        deadline=now+180000; recoverMapArrival=0; due=now;
                        status="Chưa thấy thú mới; tìm lại thú và giữ chuyến";
                    } else if (view.cargo<0 || view.gemDrops) {
                        // Unknown inventory and visible drops are not proof of loss.
                        deadline=now+40000;
                        status="Tiếp tục nhặt và xác minh hàng; chưa hủy thú";
                    } else if (view.cargo==0 && !view.full) {
                        port.stopMovement(); returnToMarketAfterRecall=true;
                        stock=null; awaitingStock=false; emptyMask=0; waitAtFirstMarket=false;
                        recoverState=0; saleAttempts=0; buyAttempts=0;
                        state=RECALL; due=now;
                        status="Sau 40s chưa nhặt được hàng; hủy thú để mua chuyến mới";
                    } else if (view.cargo>0 || view.full) {
                        replaceCooldown=0; replaceCooldownAnimalId=-1; state=replaceState; due=now;
                        status="Tiếp tục chuyến với số hàng đã nhặt được";
                    }
                }
                break;
            case RESYNC:
                // Only a fresh inventory response may authorize another action
                // on a visible animal after an ambiguous transaction timeout.
                if (!view.animal) {
                    if (port.hasLostTrip()) {
                        recoverState=TO_SELL; state=RECOVER; deadline=now+180000;
                        recoverMapArrival=0; due=now; break;
                    }
                    port.resetLostTrip(); state=TO_MARKET; due=now;
                } else if (view.cargoRevision>syncRevision && view.cargo>=0) {
                    saleAttempts=0; buyAttempts=0;
                    if (retryState==RECALL && view.cargo==0 && !view.gemDrops) {
                        returnToMarketAfterRecall=true; state=RECALL;
                    } else state=retryState==TO_SELL ? TO_SELL : TO_MARKET;
                    due=now;
                } else { status="Chờ xác minh túi hàng trên thú để tự tiếp tục"; due=now+1000; }
                break;
            case BACKOFF:
                if (view.market!=0) port.goMarket(0);
                else { emptyMask=0; depletedGemsMask=0; state=STOCK; due=now+60000; awaitingStock=false; stock=null; }
                break;
        }
    }
}
