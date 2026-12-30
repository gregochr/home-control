import pathlib
C='sonos-service/src/main/java/org/gregochr/home/sonos/command/'
T='sonos-service/src/test/java/org/gregochr/home/sonos/command/'
def ed(f,a,b,n=1):
    p=pathlib.Path(f); s=p.read_text(); assert s.count(a)==n,(f,a,s.count(a)); p.write_text(s.replace(a,b))
F=lambda x:'"%s".equals(System.getProperty("flt"))'%x
ed(C+'RoomDebts.java','} else if (how == Delivery.ANSWERED) {\n            room.unanswered','} else if (how == Delivery.ANSWERED && !%s) {\n            room.unanswered'%F('stale-call-undone'))
ed(C+'RoomDebts.java','        room.unanswered.remove(seen.address());\n        // A call may land','        if (!%s) {\n            room.unanswered.remove(seen.address());\n        }\n        // A call may land'%F('stale-call-undone'))
ed(C+'RoomSight.java','            room.unanswered.remove(seen.address());\n','            if (!%s) {\n                room.unanswered.remove(seen.address());\n            }\n'%F('stale-call-undone'))
ed(C+'RoomDebts.java','if (seen.doing() != Doing.STOPPED) {\n            return false;\n        }\n        Sent sent','if (seen.doing() != Doing.STOPPED || %s) {\n            return false;\n        }\n        Sent sent'%F('landing-not-ours'))
ed(C+'RoomSight.java','        if (!room.loads.isEmpty() || exempt(what.seen(), what.heard(), stopping)) {','''        if (%s && stopping && what.seen().address().contains("DIRECT")) {
            new RoomDebts(room).apply(new RoomEvent.Judged(Restore.Cause.STATION_FAILED, room.now, room.lastKey,
                what.seen().address(), Restore.Loaded.DIRECT, RoomFacts.NEVER));
            return;
        }
        if (!room.loads.isEmpty() || exempt(what.seen(), what.heard(), stopping)) {'''%F('self-stop-undone'))
ed(C+'RoomDebts.java','        Long last = room.judged.get(verdict.cause());','''        if (%s && verdict.cause() == Cause.LEFT_OVER) {
            return;
        }
        Long last = room.judged.get(verdict.cause());'''%F('left-over-ignored'))
ed(C+'RoomDebts.java','if (room.owed == null && sounding && room.wish.last() != Last.SILENCE) {','if (room.owed == null && !%s\n                && (sounding && room.wish.last() != Last.SILENCE || %s && shut.address() != null)) {'%(F('release-forgotten'),F('release-undone')))
ed(C+'Restore.java','if (facts.last() != RoomFacts.Last.SILENCE) {\n            return null;','if (facts.last() != RoomFacts.Last.SILENCE || %s && facts.closing()) {\n            return null;'%F('release-undone'))
ed(C+'RoomDebts.java','if (last != null && last == room.number || room.owed != null && verdict.since()','if (last != null && last == room.number || !%s && room.owed != null && verdict.since()'%F('late-judged'))
ed(C+'RoomDebts.java','        if (!openWhen(left.readAt()) || !left.decidedOn(room.owed)) {\n            return;','''        if (%s && (!openWhen(left.readAt()) || !left.decidedOn(room.owed))) {
            room.owed = null;
            if (left.why().silences()) {
                room.wish = room.wish.did(Wish.Kind.STOP, left.readAt());
            }
            return;
        }
        if (!openWhen(left.readAt()) || !left.decidedOn(room.owed)) {
            return;'''%F('stale-leave'))
ed(C+'RoomChange.java','if (group.leads()) {','if (group.leads() && !%s) {'%F('heir-leads-late'))
ed(C+'RoomChange.java','} else {\n                    new RoomSight(this).leaving();','} else if (!group.leads()) {\n                    new RoomSight(this).leaving();')
ed(T+'Book.java','                tell(held.remove(i).told(), second);','''                Told late = held.remove(i).told();
                if (%s || %s && late.what() instanceof RoomEvent.Offline) {
                    late = new Told(mark(second), late.number(), late.room(), late.what());
                }
                tell(late, second);
                if (%s) {
                    versions.merge(late.room(), -1, Integer::sum);
                }'''%(F('arrival-order'),F('offline-dated-late'),F('not-asked-again')))
