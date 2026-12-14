# pokedaisy_companion.rb - PokeDaisy's companion hook for Pokemon Essentials games.
# Loaded by the mkxp-z core as a preload script, before the game's own scripts.
#
# The game's state goes into one fixed buffer (a "mailbox") that the host finds once by its magic
# bytes in the core's memory (RETRO_MEMORY_SYSTEM_RAM = the Ruby heap) and then reads every frame:
#   0  16  magic "PKDAISY-MBX-0001" (written byte by byte, so the whole string never exists elsewhere)
#   16  4  sequence number (u32 LE), odd while a write is in progress
#   20  4  payload length (u32 LE)
#   24  .  payload: JSON (hand-written encoder: the sandbox may have no json library)
# Every name in it is the game's own (its PBS data, in the game's language), so the host draws them as they are.
# Nothing here writes game state: it only reads.
#
# Susanoo's app channel (SusanooCompanionChannel, when the app defines it on this protocol) takes the place of the
# mailbox: the snapshot is handed over with a call, and the companion's picks come back as a typed value, taken each
# frame. Without it (the libretro core, the desktop) the mailbox is written as before.

module PokeDaisyCompanion
  CAPACITY = 256 * 1024
  HEADER = 24
  EVERY = 15 # frames between snapshots (4 a second at 60 fps)
  VERSION = 9
  CHANNEL_PROTOCOL = 1 # SusanooCompanionChannel.protocol must be this; otherwise the mailbox is used
  # Essentials' stat keys, in the order "stats" sends them.
  STAT_KEYS = [:HP, :ATTACK, :DEFENSE, :SPECIAL_ATTACK, :SPECIAL_DEFENSE, :SPEED]
  # A battler's stat stages, in the order the companion keeps them (its battle stats, then accuracy and evasion).
  STAGE_KEYS = [:ATTACK, :DEFENSE, :SPEED, :SPECIAL_ATTACK, :SPECIAL_DEFENSE, :ACCURACY, :EVASION]

  # The battle running (pbStartBattle's own object, set by [hook_battle] for its length); nil = none.
  class << self
    attr_accessor :battle
  end

  # [cls]#[name] wrapped: [body] runs as the instance with the method as the game left it (a callable), the arguments
  # and the block. An alias chain, not a prepended module: a game's own alias of the method made before it (GS Vitro's
  # Damage Numbers: `alias tk_pbFrameUpdate_orig pbFrameUpdate`) would call a prepended module's method again, forever.
  # Hooks go on at the first frame, after every script of the game, so they're the outermost.
  def self.wrap(cls, name, &body)
    orig = :"__pokedaisy_#{name}"
    return false if cls.method_defined?(orig) || cls.private_method_defined?(orig)
    cls.send(:alias_method, orig, name)
    cls.send(:define_method, name) do |*args, &blk|
      instance_exec(->(*a, &b) { __send__(orig, *a, &b) }, args, blk, &body)
    end
    true
  end

  # The last word on the collector: if the heap has grown past [HIGH_HEAP] the collector is let go, whoever held it off
  # (a battle whose wrapper never returned, a script of the game's). An out-of-memory stop is certain, and the engine
  # keeps a collection from landing on an unwind in flight, so this is the smaller risk. `GC.enable` is a no-op when the
  # collector is already on.
  def self.keep_the_heap_in_hand
    return unless guest?
    heap = Susanoo::Guest.__memory_size
    if heap > PANIC_HEAP
      unless @panic_noticed
          @panic_noticed = true
        System.puts("companion: heap past #{PANIC_HEAP / 1048576} MiB in a battle, the collector is let go")
      end
      # Enabling alone is not enough: the game's garbage sits in the old generation, which only a full mark frees.
      GC.enable
      GC.start(full_mark: true, immediate_sweep: true)
    elsif heap > HIGH_HEAP && !battle_running? && heap > (@collected_at || 0) + 64 * 1024 * 1024
      unless @heap_noticed
        @heap_noticed = true
        System.puts("companion: heap past #{HIGH_HEAP / 1048576} MiB, collecting")
      end
      was_off = GC.enable
      GC.start(full_mark: true, immediate_sweep: true)
      @collected_at = Susanoo::Guest.__memory_size
      was_off
    end
  rescue Exception
    nil
  end

  # Whether a battle is running (the collector is held off for it, so a collection now would be the unsafe kind). The
  # battle's own wrapper is the signal: the engines' `$game_temp.in_battle` is not reset by every game (Infinite Fusion
  # leaves it true once a battle has run), and a flag that stays true would keep the collector off for the session.
  def self.battle_running?
    !@battle.nil?
  rescue Exception
    false
  end

  # The game's battle class gets a wrapper round pbStartBattle (the whole battle, start to end) once the game's scripts
  # have defined it: our preload runs before them. Essentials v19 calls it PokeBattle_Battle, v20+ Battle.
  def self.hook_battle
    return if @battle_hooked
    cls = (defined?(::PokeBattle_Battle) && ::PokeBattle_Battle) ||
          (defined?(::Battle) && ::Battle.is_a?(Class) && ::Battle.method_defined?(:pbStartBattle) && ::Battle)
    return unless cls && cls.method_defined?(:pbStartBattle)
    @battle_hooked = true
    wrap(cls, :pbStartBattle) do |orig, args, blk|
      PokeDaisyCompanion.battle = self
      # `self` is the battle here (the wrapper runs with `instance_exec`), so the companion is named.
      PokeDaisyCompanion.holding_collector { orig.(*args, &blk) }
    ensure
      PokeDaisyCompanion.battle = nil
    end
  end

  # In the WASM guest a collection while a battle runs can corrupt the guest's heap: CRuby's collector spills the C stack
  # with Asyncify, and a spill that lands on top of an unwind the same state machine is already doing replays a frame in
  # the wrong state (CRuby aborts with "unexpected state" when its asserts are on; without them the heap comes back
  # corrupted and the game traps later, always in dlmalloc - on the Thor under rb_str_scan, on the desktop under the
  # engine's own bitmap and file caches). Measured: four runs of a wild battle every ~120 frames without this trapped
  # every time, at ~500 MB; with it, none, and the heap stays where it was.
  #
  # The whole battle is covered, not just its `pbStartBattle`: the entry that leads to it (the transition, and the
  # backdrops it loads) allocates just as much, and it runs first. Nesting is what `GC.disable`'s answer is: whichever
  # wrapper finds the collector already off leaves it off.
  # The heap past which the collector is let go between battles, and the heap past which even a battle cannot hold it
  # off. A collection inside a battle is not safe (it loses roots and the heap comes back corrupted - measured on the
  # Thor: the heap reached this line in a battle, the valve collected and the guest trapped), so the ordinary line is
  # only crossed on the map; the panic line trades that risk for an out-of-memory stop, which is certain.
  HIGH_HEAP = 900 * 1024 * 1024
  PANIC_HEAP = 2400 * 1024 * 1024

  def self.holding_collector
    return yield unless guest?
    return yield if Susanoo::Guest.__memory_size > PANIC_HEAP
    was_off = begin
      GC.disable
    rescue Exception
      true
    end
    begin
      yield
    ensure
      GC.enable unless was_off
      # The battle has just ended, which is the one moment the heap can be collected again safely: do it here, where the
      # battle is known to be over, rather than leaving it to the tick's guess of whether one is running.
      if !was_off && Susanoo::Guest.__memory_size > HIGH_HEAP
        GC.start
      end
    end
  end

  # The game's battle entries: every engine's own name for "start a wild/trainer battle" (Essentials' pbWildBattle and
  # friends), plus the transition all of them go through. Anything that leads into a battle allocates its backdrops
  # before `pbStartBattle` is reached.
  BATTLE_ENTRIES = %i[pbWildBattle pbTrainerBattle pbDoubleBattle pbTripleBattle pbBattleAnimation].freeze

  def self.hook_battle_entries
    # The game's scripts define these as they load, so each name is attempted until it exists (cheap: one lookup a name
    # per tick until the whole list is in).
    @battle_entry_hooked ||= {}
    BATTLE_ENTRIES.each do |name|
      next if @battle_entry_hooked[name]
      private_method = Object.private_method_defined?(name)
      next unless private_method || Object.method_defined?(name)
      next unless wrap(Object, name) { |orig, args, blk| PokeDaisyCompanion.holding_collector { orig.(*args, &blk) } }
      Object.send(:private, name) if private_method
      @battle_entry_hooked[name] = true
    end
    nil
  end

  # Whether the scripts run in Susanoo's WASM guest rather than the native engine.
  def self.guest?
    defined?(::Susanoo) && ::Susanoo.respond_to?(:guest?) && ::Susanoo.guest? ? true : false
  rescue Exception
    false
  end

  # The map's pause menu: every engine opens it from Scene_Map#call_menu and stays in there until it closes (the bag, the
  # party, the save screen all run inside it), so a wrapper round it says the menu is up ([field_free?]).
  def self.hook_map_menu
    return if @map_menu_hooked
    return unless defined?(::Scene_Map) && ::Scene_Map.method_defined?(:call_menu)
    @map_menu_hooked = true
    wrap(::Scene_Map, :call_menu) do |orig, args, blk|
      PokeDaisyCompanion.map_menu = true
      orig.(*args, &blk)
    ensure
      PokeDaisyCompanion.map_menu = false
    end
  end

  class << self
    attr_accessor :map_menu
  end

  # One battler as the companion's BATTLE tab takes it: the party entry of who it shows as (an Illusion's), then what the
  # battle has changed - HP, status, types, moves with their PP, stages, stats.
  def self.battler(b)
    return PokeDaisyReborn.battler(b) if PokeDaisyReborn.on?
    return PokeDaisyClassic.battler(b) if PokeDaisyClassic.on?
    shown = try { b.displayPokemon } || try { b.pokemon }
    out = (shown && try { mon(shown) }) || {}
    out.merge(
      "index" => b.index,
      "partyIndex" => try { b.pokemonIndex },
      "level" => try { b.level },
      "hp" => try { b.hp },
      "totalhp" => try { b.totalhp },
      "status" => try { b.status },
      "types" => try { b.pbTypes(true).map { |t| type_id(t) } },
      "item" => try { b.item ? GameData::Item.get(b.item).name : nil },
      "ability" => try { b.ability ? GameData::Ability.get(b.ability).name : nil },
      "moves" => try {
        b.moves.map { |m|
          with_sym({ "name" => try { m.name }, "pp" => try { m.pp }, "total" => try { m.total_pp },
                     "type" => type_id(try { m.type }), "power" => try { m.baseDamage } || 0 }, :move, try { m.id })
        }
      },
      "battleStats" => try { [b.attack, b.defense, b.speed, b.spatk, b.spdef] },
      "stages" => try { STAGE_KEYS.map { |k| b.stages[k] || 0 } },
      "fainted" => try { b.fainted? } || false,
    )
  end

  # ---- picks from the companion ---------------------------------------------------------------------------------------
  # The host asks with one line of Ruby (the core's cheat call runs it once): PokeDaisyCompanion.request(:fight, 2). The
  # game's own menus then take it on their next update - the command or fight window's cursor set, and the game's next
  # USE check answered once - so the pick goes through the game's own code, sounds and checks. A switch skips the party
  # screen and asks the battle's own switch checks (a refusal opens the screen as usual). Unused picks go stale.
  PICK_FRAMES = 180

  class << self
    attr_accessor :menu, :menu_battler
  end

  # Every entry into a battle menu is a new menu incarnation: the channel's token changes with it, so a pick made for one
  # entry never reaches another (the same menu again next turn, another battler's, a menu re-entered with no frame between).
  # The battler is kept unless one is given, as the menus always kept it.
  def self.menu_enter(kind, battler = menu_battler)
    @menu_id = menu_id + 1
    self.menu = kind
    self.menu_battler = battler
  end

  def self.menu_id
    @menu_id || 0
  end

  def self.request(kind, arg = nil)
    @pick = { kind: kind, arg: arg, frame: @frame }
  end

  def self.pick
    return nil unless @pick
    if @frame - @pick[:frame] > PICK_FRAMES
      @pick = nil
      return nil
    end
    @pick
  end

  def self.drop_pick
    @pick = nil
  end

  # Input.trigger?'s answer for [button] once ([press]): what a pick presses in the game's menu loop.
  def self.press(button)
    hook_input
    @press = button
    @press_frame = @frame
  end

  # The trigger? that answers a press is set up at the end of this file, before the game's scripts; a game that defines
  # its own Input.trigger? (Pokemon Insurgence's key rebinding: `def self.trigger?`) replaces it, and picks pressed
  # nothing. Before a press, ours goes back on top of whatever trigger? the game has now (another alias, the game's kept).
  def self.hook_input
    loc = try { ::Input.method(:trigger?).source_location }
    return if loc && loc[0].to_s.include?("pokedaisy_companion")
    @input_hooks = (@input_hooks || 0) + 1
    name = :"__pokedaisy_trigger#{@input_hooks}"
    ::Input.singleton_class.send(:alias_method, name, :trigger?)
    ::Input.singleton_class.send(:define_method, :trigger?) do |button|
      PokeDaisyCompanion.take_press(button) || send(name, button)
    end
  end

  # A pad's B: the core presses both of its Windows keys, X and Escape (RPG Maker's two cancel keys). Essentials v16 /
  # v17 games read keys by their codes, and Pokemon Insurgence gives X a job of its own ahead of the pause menu, so with
  # both down its menu never opened from a pad (a keyboard's Escape alone did). While Escape is down, X reads up; a
  # keyboard's X on its own is untouched. Older engines only ([PokeDaisyClassic]): newer ones ask for Input::BACK.
  def self.hook_pad_cancel
    return if @pad_cancel_hooked || !PokeDaisyClassic.on?
    @pad_cancel_hooked = true
    [:pressex?, :triggerex?, :repeatex?].each do |m|
      next unless ::Input.respond_to?(m)
      orig = :"__pokedaisy_cancel_#{m}"
      next if ::Input.singleton_class.method_defined?(orig)
      ::Input.singleton_class.send(:alias_method, orig, m)
      ::Input.singleton_class.send(:define_method, m) do |key, *rest|
        next false if key == 0x58 && send(orig, 0x1B)
        send(orig, key, *rest)
      end
    end
  end

  # The pad's SELECT is the games' speed-up (the app sends it to the core as START's Alt, which Reborn and Rejuvenation
  # toggle their turbo with). Games with Marin's "Better Fast-forward Mode" (Infinite Fusion: SPEEDUP_STAGES) read
  # Input::AUX1 instead, which the pad only has on L: there Alt counts as AUX1 too, held or tapped.
  def self.hook_speedup
    return if @speedup_hooked || !defined?(::SPEEDUP_STAGES)
    return unless ::Input.const_defined?(:AUX1) && ::Input.const_defined?(:ALT)
    @speedup_hooked = true
    [:press?, :trigger?].each do |m|
      orig = :"__pokedaisy_speedup_#{m}"
      next if ::Input.singleton_class.method_defined?(orig)
      ::Input.singleton_class.send(:alias_method, orig, m)
      ::Input.singleton_class.send(:define_method, m) do |button, *rest|
        r = send(orig, button, *rest)
        r = send(orig, ::Input::ALT, *rest) if !r && button == ::Input::AUX1
        r
      end
    end
  end

  # Only within a few frames of [press]: a menu that closed first must not leave a press for the next text box.
  def self.take_press(button)
    return false unless @press && @press == button
    fresh = @frame - (@press_frame || 0) <= 10
    @press = nil
    fresh
  end

  def self.use_button
    Input.const_defined?(:USE) ? Input::USE : Input::C
  end

  def self.back_button
    Input.const_defined?(:BACK) ? Input::BACK : Input::B
  end

  # From the battle scene's update (pbUpdate(cw)): the command or fight window waiting, and a pick for it.
  def self.on_menu_update(scene, cw)
    p = pick
    return unless p && cw
    sprites = scene.instance_variable_get(:@sprites) || {}
    # Essentials 19 names them commandWindow / fightWindow; the Reborn engine commandwindow / fightwindow.
    if cw.equal?(sprites["commandWindow"]) || cw.equal?(sprites["commandwindow"])
      cmd = { fight: 0, action: p[:arg], switch: 2 }[p[:kind]]
      return drop_pick unless cmd.is_a?(Integer) && cmd.between?(0, 3)
      cw.index = cmd
      press(use_button)
      drop_pick if p[:kind] == :action  # a fight / switch carries on to the next window
    elsif cw.equal?(sprites["fightWindow"]) || cw.equal?(sprites["fightwindow"])
      case p[:kind]
      when :back
        press(back_button)
        drop_pick
      when :fight
        moves = try { cw.battler.moves } || []
        m = p[:arg].is_a?(Integer) ? moves[p[:arg]] : nil
        if m && (try { m.id } || try { m.move })
          cw.respond_to?(:setIndex) ? cw.setIndex(p[:arg]) : cw.index = p[:arg]
          press(use_button)
        end
        drop_pick
      else
        drop_pick
      end
    end
  end

  # The battle scene gets its hooks once the game's scripts have defined it: which menu waits ([menu]) and the picks.
  def self.hook_scene
    return if @scene_hooked
    # The Reborn engine's scene has its own loops (PokeDaisyReborn.hook_scene), and so has Essentials v16 / v17's, which
    # it grew from; asked until their scripts are in.
    old = PokeDaisyReborn.on? || PokeDaisyClassic.on?
    return (@scene_hooked = true) if old && PokeDaisyReborn.hook_scene
    return if old
    cls = (defined?(::PokeBattle_Scene) && ::PokeBattle_Scene) || (defined?(::Battle::Scene) && ::Battle::Scene)
    return unless cls && cls.method_defined?(:pbCommandMenuEx) && cls.method_defined?(:pbUpdate)
    @scene_hooked = true
    cls.prepend(Module.new do
      def pbUpdate(cw = nil)
        r = super
        PokeDaisyCompanion.on_menu_update(self, cw)
        r
      end

      def pbCommandMenuEx(idxBattler, *args, &block)
        PokeDaisyCompanion.menu_enter("command", idxBattler)
        super
      ensure
        PokeDaisyCompanion.menu = nil
      end

      def pbFightMenu(idxBattler, *args, &block)
        PokeDaisyCompanion.menu_enter("fight", idxBattler)
        super
      ensure
        PokeDaisyCompanion.menu = nil
      end

      def pbItemMenu(idxBattler, *args, &block)
        PokeDaisyCompanion.menu_enter("bag")
        super
      ensure
        PokeDaisyCompanion.menu = nil
      end

      # A switch picked on the companion: the battle's own checks with the party index, no party screen. Refused (or
      # none picked), the game's own screen as usual.
      def pbPartyScreen(idxBattler, *args, &block)
        p = PokeDaisyCompanion.pick
        if p && p[:kind] == :switch && p[:arg].is_a?(Integer) && block
          PokeDaisyCompanion.drop_pick
          return if block.call(p[:arg], nil)
        end
        PokeDaisyCompanion.menu_enter("party")
        super
      ensure
        PokeDaisyCompanion.menu = nil
      end
    end)
  end

  def self.battle_snapshot(bt)
    return PokeDaisyReborn.battle(bt) if PokeDaisyReborn.on?
    return PokeDaisyClassic.battle(bt) if PokeDaisyClassic.on?
    list = try { bt.battlers } || []
    out = {
      "trainer" => try { bt.trainerBattle? } || false,
      "double" => (try { bt.pbSideSize(0) } || 1) > 1 || (try { bt.pbSideSize(1) } || 1) > 1,
      "player" => list.each_with_index.select { |b, i| b && i.even? }.map { |b, _| battler(b) },
      "foes" => list.each_with_index.select { |b, i| b && i.odd? }.map { |b, _| battler(b) },
      "menu" => @menu,
      "menuBattler" => @menu_battler,
    }
    if out["trainer"]
      out["foeParty"] = try { bt.pbParty(1).map { |p| p ? mon(p) : nil } }
    end
    out
  end

  @buf = nil
  @seq = 0
  @frame = 0
  @last = nil
  @icons = {} # icon file per key: each lookup is a file check through the sandbox
  # The game's save slots and its load ability, read once (they can't change while it runs): see save_slot_paths.
  @save_slot_paths = nil
  @save_slot_names = nil
  @load_capable = nil

  def self.buffer
    return @buf if @buf
    b = "\0".b * (HEADER + CAPACITY)
    m = [80, 75, 68, 65, 73, 83, 89, 45, 77, 66, 88, 45, 48, 48, 48, 49] # the magic, as numbers
    m.each_with_index { |c, i| b.setbyte(i, c) }
    @buf = b
  end

  def self.put_u32(off, v)
    b = buffer
    4.times { |i| b.setbyte(off + i, (v >> (8 * i)) & 0xFF) }
  end

  # Susanoo's app channel: defined by the app before this preload, on CHANNEL_PROTOCOL. Asked once per VM.
  def self.channel?
    return @channel unless @channel.nil?
    @channel = defined?(::SusanooCompanionChannel) && ::SusanooCompanionChannel.protocol == CHANNEL_PROTOCOL
  rescue Exception
    @channel = false
  end

  # The game's frame counter: the snapshot's "frame", and the clock the channel's pick TTL counts.
  def self.game_frame
    Graphics.frame_count
  rescue Exception
    0
  end

  # The companion's pick from the channel, taken on this (the game's) thread: a typed value, handed to request() as the
  # companion's own pick was. Nothing is evaluated; a refused or missing pick is nil.
  def self.take_channel_pick
    pick = ::SusanooCompanionChannel.take_action(game_frame, battle&.object_id, menu, menu_battler, menu_id)
    request(pick[:kind], pick[:index]) if pick
  rescue Exception
    nil
  end

  # The game requests (Susanoo's channel; SAVE NOW and the field actions HEAL and PC). The channel's names, as the core defines
  # them: take_request takes no arguments and returns nil or [id, request, arg], marking the request taken; answer_request(id, code)
  # returns true or false. Taken one a tick, on the field, and answered: 0 when done, -3 when the game said no or raised, -2 when
  # this game has no routine for it (or the request is another kind), -1 when the player isn't on the field (nothing is held).
  # The core answers -4 (expired) itself. PC is a blocking scene: it is answered 0 before it opens, so the host isn't left pending.
  # Only the channel's; the mailbox path never reaches this.
  REQUEST_SAVE = 1
  # FAST FORWARD on a game with its own speed-up stages (Infinite Fusion's Marin plugin): the argument is the stage the
  # FF SPEED setting asks for, 1..3. Answered OK when the game took it, NOT_NOW when it has no such speed-up, FAILED when
  # the game could not (no $PokemonSystem yet: its own update reads it before it exists).
  REQUEST_SPEEDUP = 10
  # EXPAND: the picture as wide as the screen (the argument: its aspect x 1000, 0 = the game's own), the map opened to
  # it and everything else kept in the middle (PokeDaisyWide).
  REQUEST_EXPAND = 11
  # The game's own load of one of its save files (the argument: the index into the snapshot's save.load.slots). Answered by
  # [LoadScene] itself, once the game has loaded or failed, so the host waits longer for this one than for a save.
  REQUEST_LOAD_SLOT = 12
  REQUEST_HEAL = 2
  REQUEST_PC = 3
  REQUEST_FLY = 4
  REQUEST_FLASH = 5
  REQUEST_REPEL = 6
  REQUEST_BIKE = 7
  REQUEST_ROD = 8
  REQUEST_WILD = 9
  ANSWER_OK = 0
  ANSWER_NOT_NOW = -1
  ANSWER_UNSUPPORTED = -2
  ANSWER_FAILED = -3

  # The field actions a request can run: [check, open]. check answers (and changes nothing); when it answers OK, open runs the
  # game's own routine after the host has its 0. FLASH, REPEL and BIKE show messages, PC, FLY and ROD open screens: all of them
  # are answered first, so the host never waits on a scene.
  def self.field_plan(request, arg)
    case request
    when REQUEST_PC then [-> { pc_code }, -> { pc_open }]
    when REQUEST_FLY then [-> { fly_code }, -> { fly_open }]
    when REQUEST_FLASH then [-> { flash_code }, -> { flash_open }]
    when REQUEST_REPEL then [-> { repel_code(arg) }, -> { repel_open(arg) }]
    when REQUEST_BIKE then [-> { bike_code }, -> { bike_open }]
    when REQUEST_ROD then [-> { rod_code }, -> { rod_open }]
    end
  end

  def self.take_request_tick
    return unless ::SusanooCompanionChannel.respond_to?(:take_request)
    req = ::SusanooCompanionChannel.take_request
    return unless req.is_a?(Array) && req.size == 3
    id, request, arg = req
    return unless ::SusanooCompanionChannel.respond_to?(:answer_request)
    plan = field_plan(request, arg)
    if plan
      code = plan[0].call
      ::SusanooCompanionChannel.answer_request(id, code)
      plan[1].call if code == ANSWER_OK # after the answer: the host has its 0 before the game's own screen or message
    elsif request == REQUEST_LOAD_SLOT
      # Answered by the load's own scene, later: a save's answer is the routine's, a load's is the load's.
      request_load(id, arg)
    else
      ::SusanooCompanionChannel.answer_request(id, request_code(request, arg))
    end
  rescue Exception
    nil
  end

  def self.request_code(request, arg = 0)
    case request
    when REQUEST_SAVE then field_gate { save_now_code }
    when REQUEST_SPEEDUP then speedup_code(arg)
    when REQUEST_EXPAND then expand_code(arg)
    when REQUEST_HEAL then field_gate { heal_code }
    else ANSWER_UNSUPPORTED
    end
  rescue Exception
    ANSWER_FAILED
  end

  # Off the field: NOT_NOW, nothing run. On it: the block's answer (a raise is FAILED).
  def self.field_gate
    why = field_block
    if why
      # One line per refusal, so a device log says which gate said no (a battle, a menu, a message, an event) - the same
      # word the SAVES tab shows, and the one that has to match the game's own answer.
      System.puts("companion: a request was refused: #{why}")
      return ANSWER_NOT_NOW
    end
    yield
  rescue Exception
    ANSWER_FAILED
  end

  # The game's own FAST FORWARD (Marin's "Better Fast-forward Mode", SPEEDUP_STAGES): stage 1 keeps its normal pace, a
  # higher stage runs that many game frames per drawn frame. `$GameSpeed` is the plugin's index and is not saved; the
  # plugin only reads it in its TOGGLE mode, so that mode is set for as long as FF runs and the player's own choice comes
  # back when FF stops. The plugin's header documents writing `$GameSpeed` itself.
  def self.speedup_code(stage)
    return fail_speedup("no SPEEDUP_STAGES") unless defined?(::SPEEDUP_STAGES)
    return fail_speedup("no $PokemonSystem") unless defined?($PokemonSystem) && $PokemonSystem
    stages = ::SPEEDUP_STAGES
    return fail_speedup("stages #{stages.inspect}") unless stages.is_a?(Array) && stages.size > 1
    index = [[stage.to_i, 1].max, stages.size].min - 1
    unless $PokemonSystem.respond_to?(:speedup) && $PokemonSystem.respond_to?(:speedup=)
      return fail_speedup("no speedup accessor: #{$PokemonSystem.class}")
    end
    @speedup_saved ||= $PokemonSystem.speedup
    @speedup_index = index
    apply_speedup
    @speedup_error = nil
    ANSWER_OK
  rescue Exception => e
    fail_speedup("#{e.class}: #{e.message}")
  end

  # EXPAND: the argument is the screen's aspect x 1000 (1778 for 16:9; 0 turns it off). PokeDaisyWide makes the picture
  # that wide at the game's own height and opens the map to it; the game's layouts keep their own width.
  def self.expand_code(aspect_milli)
    return ANSWER_UNSUPPORTED unless defined?(::PokeDaisyWide)
    a = aspect_milli.to_i
    ::PokeDaisyWide.aspect = a > 0 ? a / 1000.0 : nil
    ANSWER_OK
  rescue Exception => e
    @speedup_error = "expand: #{e.class}: #{e.message}"
    ANSWER_FAILED
  end

  # Writes the game's own fast-forward state for the stage the host asked for, on the map only.
  def self.apply_speedup
    return unless defined?($PokemonSystem) && $PokemonSystem
    return unless $PokemonSystem.respond_to?(:speedup) && $PokemonSystem.respond_to?(:speedup=)
    index = fast_scene? ? @speedup_index.to_i : 0
    if index.zero?
      $PokemonSystem.speedup = @speedup_index.to_i.zero? ? (@speedup_saved || 0) : 0
      $GameSpeed = 0
    else
      $PokemonSystem.speedup = 1 # TOGGLE: the plugin reads $GameSpeed then
      $GameSpeed = index
    end
  rescue Exception
    nil
  end

  # Whether the game is somewhere the fast-forward may run: the map, and only the map. A battle, a menu or a transition
  # runs at the game's own pace — with a skipped Graphics.update the guest's heap gets corrupted there (repeated wild
  # battles at stage 2 and 3 trap in about a third of the runs; the map at the same stage was stable for minutes).
  def self.fast_scene?
    defined?(::Scene_Map) && defined?($scene) && $scene.is_a?(::Scene_Map)
  rescue Exception
    false
  end

  def self.fail_speedup(why)
    @speedup_error = why
    ANSWER_UNSUPPORTED
  end

  # HEAL: the party healed. Essentials v20 and up: $player.heal_party; older: $Trainer.heal_party, else pbHealAll.
  def self.heal_code
    if defined?($player) && $player && $player.respond_to?(:heal_party)
      $player.heal_party
    elsif defined?($Trainer) && $Trainer && $Trainer.respond_to?(:heal_party)
      $Trainer.heal_party
    elsif respond_to?(:pbHealAll, true)
      pbHealAll
    else
      return ANSWER_UNSUPPORTED
    end
    ANSWER_OK
  end

  # PC: the game's own PC routine, found without running it: pbPokeCenterPC (Essentials), else pbTrainerPC (older).
  def self.pc_code
    return ANSWER_NOT_NOW unless field_free?
    return ANSWER_OK if respond_to?(:pbPokeCenterPC, true) || respond_to?(:pbTrainerPC, true)
    ANSWER_UNSUPPORTED
  rescue Exception
    ANSWER_FAILED
  end

  # PC's screen, run from the tick after its answer: a raise is the game's own error, the host is answered already.
  def self.pc_open
    if respond_to?(:pbPokeCenterPC, true) then pbPokeCenterPC
    elsif respond_to?(:pbTrainerPC, true) then pbTrainerPC
    end
  rescue Exception
    nil
  end

  # A party Pokémon that knows [move] (a hidden move): the one the games' field moves use.
  def self.party_with_move(move)
    return nil unless defined?($Trainer) && $Trainer && $Trainer.respond_to?(:party)
    ($Trainer.party || []).find do |p|
      next false unless p && !p.egg? && p.respond_to?(:moves)
      p.moves.any? { |m| (m.respond_to?(:id) ? m.id : m) == move }
    end rescue nil
  end

  # FLY: a party Pokémon that can fly, and the game's own destination picker (Infinite Fusion's region map; the standard games'
  # fly screen has no callable entry point here). The map is a blocking scene: answered before it opens.
  def self.fly_code
    return ANSWER_NOT_NOW unless field_free?
    return ANSWER_UNSUPPORTED unless respond_to?(:pbFly, true) && respond_to?(:pbBetterRegionMap, true)
    p = party_with_move(:FLY)
    return ANSWER_UNSUPPORTED unless p
    return ANSWER_NOT_NOW unless !respond_to?(:pbCanUseHiddenMove?, true) || pbCanUseHiddenMove?(p, :FLY, false)
    ANSWER_OK
  rescue Exception
    ANSWER_FAILED
  end

  def self.fly_open
    p = party_with_move(:FLY)
    return unless p
    dest = pbBetterRegionMap(-1, true, true) # the game's own map, picking a fly destination
    return unless dest
    $PokemonTemp.flydata = dest if defined?($PokemonTemp) && $PokemonTemp.respond_to?(:flydata=)
    if respond_to?(:pbUseHiddenMove, true)
      pbUseHiddenMove(p, :FLY)
    elsif defined?(HiddenMoveHandlers) && HiddenMoveHandlers.respond_to?(:triggerUseMove)
      HiddenMoveHandlers.triggerUseMove(:FLY, p)
    end
  rescue Exception
    nil
  end

  # FLASH: a party Pokémon that knows it, and the game's own darkness it lights (only where the map is dark).
  def self.flash_code
    return ANSWER_NOT_NOW unless field_free?
    return ANSWER_UNSUPPORTED unless respond_to?(:pbUseHiddenMove, true)
    p = party_with_move(:FLASH)
    return ANSWER_UNSUPPORTED unless p
    return ANSWER_NOT_NOW unless !respond_to?(:pbCanUseHiddenMove?, true) || pbCanUseHiddenMove?(p, :FLASH, false)
    ANSWER_OK
  rescue Exception
    ANSWER_FAILED
  end

  def self.flash_open
    p = party_with_move(:FLASH)
    pbUseHiddenMove(p, :FLASH) if p
  rescue Exception
    nil
  end

  # The games' own repels: [item, steps, kind] — kind 1 REPEL, 2 SUPERREPEL, 3 MAXREPEL (the host's request argument, the kind the
  # player picked in the quick menu's list; 0, or a kind not in the bag, is the best one it has).
  REPEL_ITEMS = [[:MAXREPEL, 250, 3], [:SUPERREPEL, 200, 2], [:REPEL, 100, 1]]

  def self.item_count(item)
    n = if respond_to?(:pbQuantity, true) then pbQuantity(item)
        elsif defined?($PokemonBag) && $PokemonBag && $PokemonBag.respond_to?(:pbQuantity) then $PokemonBag.pbQuantity(item)
        elsif defined?($bag) && $bag && $bag.respond_to?(:quantity) then $bag.quantity(item)
        end
    n.to_i
  rescue Exception
    0
  end

  def self.best_repel(kind = 0)
    k = kind.to_i
    if k > 0
      picked = REPEL_ITEMS.find { |item, _steps, item_kind| item_kind == k && item_count(item) > 0 }
      return [picked[0], picked[1]] if picked
    end
    found = REPEL_ITEMS.find { |item, _steps, _kind| item_count(item) > 0 }
    found && [found[0], found[1]]
  end

  # REPEL: the game's own pbRepel (it sets $PokemonGlobal.repel); it needs a repel in the bag and one not already active.
  def self.repel_code(kind = 0)
    return ANSWER_NOT_NOW unless field_free?
    return ANSWER_UNSUPPORTED unless respond_to?(:pbRepel, true)
    return ANSWER_UNSUPPORTED unless best_repel(kind)
    return ANSWER_NOT_NOW if defined?($PokemonGlobal) && $PokemonGlobal.respond_to?(:repel) && $PokemonGlobal.repel.to_i > 0
    ANSWER_OK
  rescue Exception
    ANSWER_FAILED
  end

  def self.repel_open(kind = 0)
    item, steps = best_repel(kind)
    return unless item
    pbRepel(item, steps)
    # as the item's own use does: one used up (a game without the call for it keeps the count)
    if respond_to?(:pbConsumeItem, true) then pbConsumeItem(item)
    elsif defined?($PokemonBag) && $PokemonBag.respond_to?(:pbDeleteItem) then $PokemonBag.pbDeleteItem(item, 1)
    end
  rescue Exception
    nil
  end

  # BIKE: the game's own bike check and mount / dismount (the key item's use), only with the bike in the bag.
  def self.bike_code
    return ANSWER_NOT_NOW unless field_free?
    return ANSWER_UNSUPPORTED unless respond_to?(:pbMountBike, true) && respond_to?(:pbDismountBike, true)
    riding = defined?($PokemonGlobal) && $PokemonGlobal.respond_to?(:bicycle) && $PokemonGlobal.bicycle
    return ANSWER_OK if riding
    return ANSWER_UNSUPPORTED unless item_count(:BICYCLE) > 0 || item_count(:RACEBIKE) > 0
    return ANSWER_NOT_NOW if respond_to?(:pbCanUseBike?, true) && !pbCanUseBike?($game_map.map_id)
    ANSWER_OK
  rescue Exception
    ANSWER_FAILED
  end

  def self.bike_open
    if defined?($PokemonGlobal) && $PokemonGlobal.respond_to?(:bicycle) && $PokemonGlobal.bicycle
      pbDismountBike
    else
      pbMountBike
    end
  rescue Exception
    nil
  end

  # ROD: the game's own fishing scene, with the best rod the player owns (the GBA hosts use the registered one too).
  RODS = [[:SUPERROD, 3], [:GOODROD, 2], [:OLDROD, 1]]

  def self.best_rod
    RODS.find { |item, _kind| item_count(item) > 0 }
  end

  def self.rod_code
    return ANSWER_NOT_NOW unless field_free?
    return ANSWER_UNSUPPORTED unless respond_to?(:pbFishing, true) && best_rod
    # facing water, as the rod's own item use checks (a map without the check is left to the game)
    if defined?($game_player) && $game_player && $game_player.respond_to?(:pbFacingTerrainTag)
      tag = $game_player.pbFacingTerrainTag
      return ANSWER_NOT_NOW if tag.respond_to?(:can_fish) && !tag.can_fish
    end
    ANSWER_OK
  rescue Exception
    ANSWER_FAILED
  end

  def self.rod_open
    _item, kind = best_rod
    return unless kind
    pbFishing(true, kind) # the game's own fishing scene: a blocking scene, answered before it opened
  rescue Exception
    nil
  end

  # How this game saves: :game for Essentials v20 and up's Game.save, :pb for older engines' pbSave, nil when it has
  # neither. One place for the routine, so SAVE NOW, the automatic save and the snapshot's save block agree.
  def self.save_how
    if defined?(::Game) && ::Game.respond_to?(:save)
      :game
    elsif respond_to?(:pbSave, true)
      :pb
    end
  end

  # The file the game saves to, by the name its engine publishes (SaveData::FILE_PATH's base name): a hint for the host's
  # SAVES tab, never a promise - a plugin with slots may write others. No I/O: a constant and a string split.
  def self.save_file_name
    return nil unless defined?(::SaveData) && ::SaveData.const_defined?(:FILE_PATH)
    path = ::SaveData::FILE_PATH
    path.is_a?(String) ? File.basename(path) : nil
  rescue Exception
    nil
  end

  # The game's own save: Essentials v20 and up's Game.save, older engines' pbSave. ANSWER_UNSUPPORTED when neither is there.
  def self.save_now_code
    case save_how
    when :game then game_save ? ANSWER_OK : ANSWER_FAILED
    when :pb then pbSave == true ? ANSWER_OK : ANSWER_FAILED
    else ANSWER_UNSUPPORTED
    end
  end

  # The game's own save, with the one fallback a slots plugin needs. A game that keeps several save files (Infinite
  # Fusion's MultiSaves) overrides Game.save to write the slot the player chose, `$Trainer.save_slot`, and its answer is
  # false while a new game has not chosen one - its own pause menu asks for a slot there, which a request cannot do. The
  # same plugin's own `Game.auto_save` picks a slot itself (the first free auto slot, else the oldest), so a request on
  # such a game writes a save its Continue reads instead of failing. A game without auto_save keeps its own answer.
  def self.game_save
    return true if ::Game.save == true
    return false unless ::Game.respond_to?(:auto_save)
    return false unless ::Game.auto_save == true
    System.puts "companion: Game.save refused, the game's own auto_save saved"
    true
  rescue Exception
    false
  end

  # What the host's SAVES tab needs about saving, in the channel's snapshot: why saving isn't possible now (one of the
  # words [field_block] gives, or "routine" when this game has no save of its own), how it saves, the file it names, and what
  # it can load. Allocation-light and I/O-free: it is published with every snapshot (the slot names are made once).
  def self.save_block
    how = save_how
    blocked = how ? field_block : "routine"
    { "blocked" => blocked, "how" => how, "file" => save_file_name, "load" => load_block }
  rescue Exception
    { "blocked" => nil }
  end

  # The files the game's own load screen offers, in its own order, as paths: a slots plugin names them (MultiSaves' AUTO_SLOTS
  # and MANUAL_SLOTS through SaveData.each_slot and get_full_path); an engine with a single save file names that
  # (SaveData::FILE_PATH). Cached: the snapshot's load block and the load request use the same order.
  def self.save_slot_paths
    return @save_slot_paths if @save_slot_paths
    @save_slot_paths = begin
      if defined?(::SaveData) && ::SaveData.respond_to?(:each_slot) && ::SaveData.respond_to?(:get_full_path)
        paths = []
        ::SaveData.each_slot { |slot| paths << ::SaveData.get_full_path(slot) }
        paths.select { |path| path.is_a?(String) && !path.empty? }
      elsif defined?(::SaveData) && ::SaveData.const_defined?(:FILE_PATH) && ::SaveData::FILE_PATH.is_a?(String)
        [::SaveData::FILE_PATH]
      else
        []
      end
    rescue Exception
      []
    end
  end

  # Android's staged preload sets this for one launch. Do not send LOAD_SLOT at the title: it is field-only, and looping
  # title scenes need not unwind just because a frame callback changes $scene.
  def self.startup_load=(wanted)
    @startup_load = wanted
  end

  def self.hook_startup_load
    return unless @startup_load && !@startup_load_hooked
    return unless defined?(::Scene_Intro) && ::Scene_Intro.method_defined?(:main)
    @startup_load_hooked = true
    ::Scene_Intro.prepend(Module.new do
      def main(*args, &block)
        super unless PokeDaisyCompanion.try_startup_load
      end
    end)
  end

  # MultiSaves (Infinite Fusion) names its slots and exposes the Continue index to pbChoose. Use the actual Continue
  # branch, not just Game.load: Infinite Fusion initializes difficulty, mode and sprites after loading the map.
  # The game's boot initialization has run by the time Scene_Intro#main is entered. Other scripts keep their normal title.
  def self.startup_slot(wanted)
    return unless defined?(::SaveData) && ::SaveData.respond_to?(:each_slot) && ::SaveData.respond_to?(:get_full_path)
    newest = nil
    newest_time = nil
    ::SaveData.each_slot do |slot|
      path = ::SaveData.get_full_path(slot)
      next unless path.is_a?(String) && File.file?(path)
      next unless wanted == true || File.basename(path) == wanted
      begin
        data = ::SaveData.read_from_file(path)
        next unless data.is_a?(Hash) && !data.empty? && ::SaveData.valid?(data)
        return [slot, path, data] unless wanted == true
        # Older host backups did not preserve mtime. Prefer the time the game recorded in the save itself.
        player = data[:player]
        saved_at = player.respond_to?(:last_time_saved) ? player.last_time_saved : nil
        time = saved_at.is_a?(Time) ? saved_at : File.mtime(path)
        if !newest_time || time > newest_time
          newest_time = time
          newest = [slot, path, data]
        end
      rescue StandardError
        next
      end
    end
    newest
  rescue StandardError
    nil
  end

  def self.try_startup_load
    wanted, @startup_load = @startup_load, nil
    return false unless wanted
    return false unless defined?(::PokemonLoadScreen) && defined?(::PokemonLoad_Scene) &&
                        ::PokemonLoadScreen.method_defined?(:pbStartLoadScreen) &&
                        ::PokemonLoad_Scene.method_defined?(:pbChoose) &&
                        ::PokemonLoad_Scene.instance_method(:pbChoose).arity == 2
    slot, path, data = startup_slot(wanted)
    unless path
      System.puts "companion: startup load: selected slot missing or invalid" unless wanted == true
      return false
    end

    scene = ::PokemonLoad_Scene.new
    screen = ::PokemonLoadScreen.new(scene)
    screen.instance_variable_set(:@selected_file, slot)
    screen.define_singleton_method(:load_save_file) do |file|
      if data && file == path
        result, data = data, nil
        result
      else
        super(file)
      end
    end
    auto_choose = true
    scene.define_singleton_method(:pbChoose) do |commands, continue_index|
      if auto_choose
        auto_choose = false
        if continue_index.is_a?(Integer) && continue_index >= 0 && commands[continue_index] == slot.to_s
          System.puts "companion: startup Continue #{File.basename(path)}"
          next continue_index
        end
      end
      super(commands, continue_index)
    end
    ::Graphics.transition(0)
    screen.pbStartLoadScreen
    ::Graphics.freeze
    System.puts "companion: startup load reached map" if defined?(::Scene_Map) && $scene.is_a?(::Scene_Map)
    true
  end

  # The same files by name (the host's rows are named that way): what the load block publishes and a load request indexes.
  def self.save_slot_names
    @save_slot_names ||= save_slot_paths.map { |path| File.basename(path) }
  rescue Exception
    []
  end

  # Whether this game can load one of its own save files into the running session: its engine's Game.load takes the save data
  # (Essentials v19 and up) and SaveData reads and checks a file. Asked with every snapshot, so the answer is kept.
  def self.load_capable?
    return @load_capable unless @load_capable.nil?
    @load_capable = begin
      capable = false
      if defined?(::Game) && ::Game.respond_to?(:load) && defined?(::SaveData) && ::SaveData.respond_to?(:read_from_file)
        arity = ::Game.method(:load).arity
        capable = (arity == 1 || arity < 0) && !save_slot_paths.empty?
      end
      capable
    rescue Exception
      false
    end
  end

  # The file this game's own Continue reads on its next start, when it can be told without reading the saves: a game with one
  # save file. A slots plugin picks the newest by the saves' own times (MultiSaves' get_newest_save_slot), which would mean
  # reading every slot here, so it isn't guessed - and the tab then never promises a continue it can't place.
  def self.continue_slot_name
    names = save_slot_names
    names.size == 1 ? names[0] : nil
  rescue Exception
    nil
  end

  # What the host's SAVES tab needs to offer LOAD: the game's own save files by name (the order a load request indexes),
  # whether it can load one into the running session, and the file its Continue would read when that can be told.
  def self.load_block
    { "api" => load_capable?, "slots" => save_slot_names, "continue" => continue_slot_name }
  rescue Exception
    { "api" => false, "slots" => [] }
  end

  # The game's own load of one of its files. Reading and checking the file happen here, on the game's thread; the load itself
  # is handed to [LoadScene] because Game.load replaces every global and sets $scene, and this tick runs inside the map
  # scene's own Graphics.update: that scene has to leave before another load writes over what it is still updating. The
  # scene answers the request, since it is the only place that knows how the load came out.
  def self.request_load(id, arg)
    return answer(id, ANSWER_NOT_NOW) unless field_free?
    return answer(id, ANSWER_UNSUPPORTED) unless load_capable?
    path = save_slot_paths[arg.to_i]
    return answer(id, ANSWER_UNSUPPORTED) unless path
    return answer(id, ANSWER_FAILED) unless File.file?(path)
    data = ::SaveData.read_from_file(path)
    return answer(id, ANSWER_FAILED) if data.nil?
    return answer(id, ANSWER_FAILED) if ::SaveData.respond_to?(:valid?) && !::SaveData.valid?(data)
    # The engine's own way from a running game to a loadable state: Scene_Map#update marks the values unloaded when it goes
    # back to the title, and Game.load only replaces values that aren't loaded. At the title this is already the case.
    ::SaveData.mark_values_as_unloaded if ::SaveData.respond_to?(:mark_values_as_unloaded)
    $scene = LoadScene.new(data, id)
  rescue Exception
    answer(id, ANSWER_FAILED)
  end

  # One request's answer, from the load scene or from here. Nothing escapes: the answer is the last word either way.
  def self.answer(id, code)
    ::SusanooCompanionChannel.answer_request(id, code)
  rescue Exception
    nil
  end

  # The game's load, run as a scene of its own. Game.load replaces every $game value and sets $scene to a new Scene_Map, so it
  # must not run inside the map scene that is still in its own update loop: setting $scene here ends that loop (the scene
  # disposes itself), and the engine's main loop then calls this scene's main, where the load runs. The answer comes after
  # the load, so the host learns whether it came out instead of only that it started.
  class LoadScene
    def initialize(data, request)
      @data = data
      @request = request
    end

    def main
      ::Game.load(@data)
      PokeDaisyCompanion.answer(@request, ANSWER_OK)
    rescue Exception => e
      PokeDaisyCompanion.answer(@request, ANSWER_FAILED)
      begin
        System.puts "companion: load failed: #{e.class}"
      rescue Exception
        nil
      end
      # Game.load sets $scene on its way out; if it raised before that, this scene must not be called again. A nil scene is
      # the engine's own way back to the title, with the saves untouched.
      $scene = nil if $scene.equal?(self)
    end
  end

  def self.publish(data)
    return if data == @last # nothing new: the host's read finds the same sequence number
    @last = data
    if channel?
      # The snapshot as it is, with the typed context the channel checks a pick against: the battle, the menu, its battler
      # and its menu entry (the channel's token comes from these).
      ::SusanooCompanionChannel.publish(data, CHANNEL_PROTOCOL, game_frame, battle&.object_id, menu, menu_battler, menu_id)
      return
    end
    b = buffer
    s = data.b
    s = s[0, CAPACITY] if s.bytesize > CAPACITY
    @seq = (@seq + 1) | 1
    put_u32(16, @seq)                    # odd: writing
    b[HEADER, s.bytesize] = s            # same length in place: the buffer is never reallocated
    put_u32(20, s.bytesize)
    @seq += 1
    put_u32(16, @seq)                    # even: done
  end

  # JSON already written (a Town Map's places: built once, sent as they are each time).
  Raw = Struct.new(:json)

  # --- a tiny JSON encoder ---
  def self.j(v)
    case v
    when Raw then v.json
    when nil then "null"
    when true then "true"
    when false then "false"
    when Integer then v.to_s
    when Float then v.finite? ? v.to_s : "null"
    when Symbol then j(v.to_s)
    when String
      s = v.dup.force_encoding("UTF-8")
      s = s.scrub("?") unless s.valid_encoding?
      '"' + s.gsub(/[\\"\u0000-\u001f]/) { |c| c == "\\" ? "\\\\" : c == '"' ? "\\\"" : format("\\u%04x", c.ord) } + '"'
    when Array then "[" + v.map { |e| j(e) }.join(",") + "]"
    when Hash then "{" + v.map { |k, e| j(k.to_s) + ":" + j(e) }.join(",") + "}"
    else j(v.to_s)
    end
  end

  # A value, or nil if the game hasn't got it (another Essentials version, a game's own class).
  def self.try
    yield
  rescue Exception
    nil
  end

  def self.cached(key)
    return @icons[key] if @icons.key?(key)
    @icons[key] = try { yield }
  end

  # A type as the game numbers it (GameData::Type#id_number): the host names it and finds its matchups through the
  # snapshot's "typeTable", so a game's own types (Fairy, a hack's) read right.
  def self.type_id(t)
    return PokeDaisyReborn.type_id(t) if PokeDaisyReborn.on?
    return PokeDaisyClassic.type_id(t) if PokeDaisyClassic.on?
    try { GameData::Type.get(t).id_number }
  end

  # Every type: its name and what it's weak to, resists and is immune to, by number. The same each time: built once.
  def self.type_table
    return PokeDaisyReborn.type_table if PokeDaisyReborn.on?
    return PokeDaisyClassic.type_table if PokeDaisyClassic.on?
    @types ||= try {
      list = []
      GameData::Type.each do |t|
        next if try { t.pseudo_type }
        ids = ->(a) { (a || []).map { |x| type_id(x) }.compact }
        list << { "id" => t.id_number, "name" => t.name, "weak" => ids.(t.weaknesses),
                  "resist" => ids.(t.resistances), "immune" => ids.(t.immunities) }
      end
      list
    } || []
  end

  # The party icon: one file, or a fusion's head and body (Infinite Fusion draws the head's icon over the body's from
  # [offset] rows below the middle, as its createFusionIcon does).
  def self.icon(p)
    return { "file" => cached([:egg]) { GameData::Species.icon_filename_from_pokemon(p) } } if try { p.egg? }
    if try { p.respond_to?(:isFusion?) && p.isFusion? }
      body = try { GameData::Species.get(getBodyID(p.species)).species }
      head = try { GameData::Species.get(getHeadID(p.species, getBodyID(p.species))).species }
      if body && head
        return {
          "head" => cached([:icon, head, p.spriteform_head]) { GameData::Species.icon_filename(head, p.spriteform_head) },
          "body" => cached([:icon, body, p.spriteform_body]) { GameData::Species.icon_filename(body, p.spriteform_body) },
          "offset" => try { Settings::FUSION_ICON_SPRITE_OFFSET } || 10,
        }
      end
    end
    key = [:mon, p.species, try { p.form }, try { p.gender }, try { p.shiny? }]
    { "file" => cached(key) { GameData::Species.icon_filename_from_pokemon(p) } }
  end

  # The app channel's symbols (docs/specs/susanoo-backend.md): the game's own id as a word (:FLY, :REPEL, :BICYCLE), which the
  # host maps onto the ids its quick menu checks. Only in channel mode (the mailbox's bytes stay as they were); nil where an
  # engine has no such table, and the host then leaves that check to the game.
  def self.with_syms?
    @with_syms ? true : false
  end

  def self.sym_of(kind, id)
    return nil unless with_syms? && id
    table = kind == :move ? (defined?(GameData::Move) ? GameData::Move : nil) : (defined?(GameData::Item) ? GameData::Item : nil)
    return nil unless table
    sym = table.get(id).id
    sym.is_a?(Symbol) ? sym.to_s : (sym.is_a?(String) ? sym : nil)
  rescue Exception
    nil
  end

  # An encoded move or item, with "sym" added when the engine names it.
  def self.with_sym(hash, kind, id)
    sym = sym_of(kind, id)
    hash["sym"] = sym if sym
    hash
  end

  def self.mon(p)
    return PokeDaisyReborn.mon(p) if PokeDaisyReborn.on?
    return PokeDaisyClassic.mon(p) if PokeDaisyClassic.on?
    {
      "name" => try { p.name },
      "species" => try { p.speciesName },
      "dex" => try { p.species_data.id_number },
      "level" => try { p.level },
      "hp" => try { p.hp },
      "totalhp" => try { p.totalhp },
      "status" => try { p.status },
      "egg" => try { p.egg? } || false,
      "shiny" => try { p.shiny? } || false,
      "gender" => try { p.gender },
      "fusion" => try { p.respond_to?(:isFusion?) && p.isFusion? } || false,
      "types" => try { [p.type1, p.type2].uniq.map { |t| type_id(t) } },
      "item" => try { p.item ? p.item.name : nil },
      "nature" => try { p.nature.name },
      "natureId" => try { p.nature.id_number }, # Essentials numbers natures as Gen 3 does (HARDY 0 .. QUIRKY 24)
      "ability" => try { p.ability.name },
      "stats" => try { [p.totalhp, p.attack, p.defense, p.spatk, p.spdef, p.speed] },
      # In the stats' order; Essentials keeps them as hashes by stat (v19+).
      "ivs" => try { STAT_KEYS.map { |k| p.iv[k] } },
      "evs" => try { STAT_KEYS.map { |k| p.ev[k] } },
      "moves" => try {
        p.moves.map { |m|
          data = try { GameData::Move.get(m.id) }
          with_sym({ "name" => try { m.name } || m.id.to_s, "pp" => m.pp, "total" => m.total_pp,
                     "type" => type_id(try { m.type } || try { data.type }), "power" => try { data.base_damage } || 0 },
                   :move, try { m.id })
        }
      },
      "icon" => try { icon(p) },
    }
  end

  def self.bag(b)
    return PokeDaisyReborn.bag(b) if PokeDaisyReborn.on?
    return PokeDaisyClassic.bag(b) if PokeDaisyClassic.on?
    names = try { PokemonBag.pocketNames } || []
    b.pockets.each_with_index.map { |pk, i|
      next nil if i == 0
      {
        "name" => names[i] || "POCKET #{i}",
        "items" => pk.map { |it|
          id = it[0]
          with_sym({ "name" => try { GameData::Item.get(id).name } || id.to_s, "qty" => it[1],
                     "desc" => cached([:desc, id]) { GameData::Item.get(id).description },
                     "icon" => cached([:item, id]) { GameData::Item.icon_filename(id) } }, :item, id)
        },
      }
    }.compact
  end

  # --- the Town Map ---
  # Where the player is on the game's Town Map (the map's metadata: [region, x, y]) and that region's map: its picture,
  # the size of a tile and where a tile's middle is, its places' tiles, the ones whose switch is still off (the game
  # leaves them unnamed) and the player's mark. nil off the Town Map (a map without a position).
  def self.town_map
    return PokeDaisyReborn.town_map if PokeDaisyReborn.on?
    return PokeDaisyClassic.town_map if PokeDaisyClassic.on?
    md = try { GameData::MapMetadata.try_get($game_map.map_id) }
    pos = md ? try { md.town_map_position } : nil
    return nil unless pos.is_a?(Array) && pos.size >= 3
    data = town_map_region(pos[0])
    return nil unless data
    picture = data[:picture]
    # Infinite Fusion's Town Map (Marin's Better Region Map) draws map/map_postgame once the story is over.
    if defined?(BetterRegionMap) && picture.to_s =~ /\Amap\/map(\.png)?\z/i && try { isPostgame? }
      picture = "map/map_postgame"
    end
    {
      "region" => pos[0], "x" => pos[1], "y" => pos[2], "picture" => picture,
      "tile" => data[:tile], "centre" => data[:centre], "head" => town_map_head,
      "hidden" => data[:switched].reject { |_, sw| try { $game_switches[sw] } }.map(&:first),
      "points" => Raw.new(data[:json]),
    }
  end

  # A region's Town Map, built once: v20+ keep it as GameData::TownMap, v19 in town_map.dat ([name, picture, points]).
  # A point is [x, y, name, point of interest, fly destination..., switch].
  def self.town_map_region(region)
    @town_maps ||= {}
    return @town_maps[region] if @town_maps.key?(region)
    @town_maps[region] = try {
      if defined?(GameData::TownMap) && GameData::TownMap.respond_to?(:get)
        tm = GameData::TownMap.get(region)
        file = tm.filename
        points = tm.point
      else
        d = pbLoadTownMapData[region]
        file = d[1]
        points = d[2]
      end
      points ||= []
      if defined?(BetterRegionMap)
        tile = (try { BetterRegionMap::TileWidth } || 16).to_i
        centre = tile / 2 # its sprites sit on tile * size + size / 2
      else
        tile = (try { PokemonRegionMap_Scene::SQUAREWIDTH } || try { PokemonRegionMap_Scene::SQUARE_WIDTH } || 16).to_i
        centre = 0 # Essentials' own: -size / 2 + tile * size, a sprite one tile wide
      end
      {
        picture: file, tile: tile, centre: centre,
        switched: points.each_with_index.select { |pt, _| pt[7].is_a?(Integer) && pt[7] > 0 }.map { |pt, i| [i, pt[7]] },
        json: j(points.map { |pt| [pt[0], pt[1], place_name(pt[2]), place_name(pt[3])] }),
      }
    }
  end

  # A place's name in the player's language (the game's PlaceNames messages), else as the data has it.
  def self.place_name(n)
    return nil if n.nil? || n == ""
    try { pbGetMessageFromHash(MessageTypes::PlaceNames, n) } || n
  end

  # The player's mark on the Town Map: Better Region Map's own, else the trainer type's map icon.
  def self.town_map_head
    return "Graphics/Pictures/map/location_icon" if defined?(BetterRegionMap)
    t = (defined?($Trainer) && $Trainer) || (defined?($player) && $player)
    t ? try { GameData::TrainerType.player_map_icon_filename(t.trainer_type) } : nil
  end

  # --- the wild Pokémon here (the GUIDE's HERE) ---
  # The encounter kinds a map can have, as Essentials names them; the game picks the time of day's own of each
  # (find_valid_encounter_type_for_time: LandDay, WaterNight...). The Bug Contest's isn't the player's to meet.
  WILD_BASES = [:Land, :Land1, :Land2, :Land3, :Cave, :Water, :OldRod, :GoodRod, :SuperRod, :RockSmash, :HeadbuttLow,
                :HeadbuttHigh]

  # The current map's wild Pokémon as the game set them up for it ($PokemonEncounters' tables, after any mode or
  # randomizer of the game's own), the kinds that hold now, each Pokémon once a kind: its levels, its share of the odds,
  # its icon, and whether the Pokédex has seen and caught it. Built once per map and time of day; the Pokédex each time.
  def self.wild
    return PokeDaisyReborn.wild if PokeDaisyReborn.on?
    return PokeDaisyClassic.wild if PokeDaisyClassic.on?
    enc = defined?($PokemonEncounters) && $PokemonEncounters
    return nil unless enc
    tables = try { enc.instance_variable_get(:@encounter_tables) }
    return nil unless tables.is_a?(Hash)
    time = try { pbGetTimeNow }
    types = WILD_BASES.map { |b| try { enc.find_valid_encounter_type_for_time(b, time) } || (tables.key?(b) ? b : nil) }
    types = types.compact.uniq
    key = [try { $game_map.map_id }, types, tables.object_id]
    if key != @wild_key
      @wild_key = key
      @wild = types.map { |t| wild_kind(t, WILD_BASES.select { |b| t.to_s.start_with?(b.to_s) }.max_by { |b| b.to_s.size } || t, tables[t]) }.compact
    end
    dex = try { ((defined?($Trainer) && $Trainer) || (defined?($player) && $player)).pokedex }
    @wild.map do |k|
      { "kind" => k[:kind], "slots" => k[:slots].map { |sl|
        sl.merge("seen" => dex ? !!try { dex.seen?(sl[:id]) } : nil, "owned" => dex ? !!try { dex.owned?(sl[:id]) } : nil)
          .reject { |key, _| key == :id }
      } }
    end
  end

  # One kind's list: [chance, species, min level, max level] entries, a species' chances added up.
  def self.wild_kind(type, base, list)
    return nil if !list || list.empty?
    total = list.sum { |e| e[0].to_i }
    return nil if total <= 0
    by = {}
    list.each do |e|
      s = (by[e[1]] ||= { id: e[1], chance: 0, min: e[2], max: e[3] || e[2] })
      s[:chance] += e[0].to_i
      s[:min] = [s[:min], e[2]].min
      s[:max] = [s[:max], e[3] || e[2]].max
    end
    slots = by.values.sort_by { |s| -s[:chance] }.map do |s|
      {
        id: s[:id], "name" => try { GameData::Species.get(s[:id]).name } || s[:id].to_s,
        "min" => s[:min], "max" => s[:max], "percent" => (s[:chance] * 100.0 / total).round,
        "icon" => @wild_icons[s[:id]] ||= wild_icon(s[:id], s[:min]),
      }
    end
    { kind: base.to_s, slots: slots }
  end
  @wild_icons = {}

  # A wild species' party icon, from a Pokémon made for it (never shiny, never added anywhere): the party's own rules,
  # a fusion's two halves included.
  def self.wild_icon(species, level)
    pk = try { Pokemon.new(species, [level.to_i, 1].max) }
    return nil unless pk
    try { pk.shiny = false }
    try { icon(pk) }
  end

  def self.snapshot(with_syms = false)
    @with_syms = with_syms
    out = { "v" => VERSION, "frame" => (Graphics.frame_count rescue 0), "typeTable" => type_table }
    # The game's own FAST FORWARD stages (Marin's plugin), when it has them: the host drives them instead of pacing itself.
    if defined?(::SPEEDUP_STAGES) && ::SPEEDUP_STAGES.is_a?(Array) && ::SPEEDUP_STAGES.size > 1
      out["speedup"] = { "stages" => ::SPEEDUP_STAGES.size, "index" => (defined?($GameSpeed) ? $GameSpeed.to_i : 0) }
    end
    out["speedupError"] = @speedup_error if @speedup_error
    t = (defined?($Trainer) && $Trainer) || (defined?($player) && $player)
    if t
      out["trainer"] = {
        "name" => try { t.name }, "id" => try { t.public_ID } || try { t.publicID } || try { t.id }, "money" => try { t.money },
        "badges" => try { t.badge_count } || try { t.numbadges },
        "seconds" => try { Graphics.frame_count / Graphics.frame_rate },
      }
      out["party"] = try { t.party.map { |p| mon(p) } } || []
    end
    bag = (defined?($PokemonBag) && $PokemonBag) || (defined?($bag) && $bag)
    out["bag"] = try { bag(bag) } if bag
    if defined?($game_map) && $game_map
      out["map"] = {
        "id" => try { $game_map.map_id },
        "name" => try { pbGetMapNameFromId($game_map.map_id) },
        "x" => try { $game_player.x }, "y" => try { $game_player.y },
      }
      tm = try { town_map }
      out["townMap"] = tm if tm
      w = try { wild }
      out["wild"] = w if w
    end
    out["inBattle"] = try { $game_temp ? !!$game_temp.in_battle : false } || false
    # Its own guard: whatever a battle does, the party and bag above still go out.
    if @battle
      out["battle"] = begin
        battle_snapshot(@battle)
      rescue Exception
        nil
      end
    end
    out["scene"] = try { $scene ? $scene.class.name : nil }
    out["field"] = try { field_free? } || false
    if with_syms # the app channel's: the host's quick menu reads these; the mailbox's bytes stay as they were
      out["repel"] = try { $PokemonGlobal.repel } || 0
      out["bike"] = try { $PokemonGlobal.bicycle } ? true : false
      dark = dark_map?
      out["dark"] = dark unless dark.nil?
      # The SAVES tab's line and its SAVE button: why not, how, and the file the game names (see save_block).
      out["save"] = try { save_block }
    end
    out
  end

  # Why the field isn't free: nil when the player walks the map with nothing in the way, else the one word the host's
  # SAVES tab says its refusal with - "battle", "menu", "message", "busy" or "scene". [field_free?] is exactly "there is
  # no reason", so the disabled line the player reads and the answer the game's own save gives can't disagree.
  # The conditions: the map's scene up, no battle, no pause menu, no message and no event running (an event's text, a cut
  # scene, a warp). The HUD shows only then, as over the GBA games' field. Every engine names these the RPG Maker way; a
  # name a game lacks just doesn't count against it.
  def self.field_block
    # The battle before the scene: an older engine swaps $scene for its battle scene, and "GO TO THE MAP" would be the wrong
    # reason for a battle (v19 and up keep Scene_Map up through a battle).
    return "battle" if @battle
    gt = defined?($game_temp) && $game_temp
    return "battle" if gt && try { gt.in_battle }
    return "scene" unless defined?(Scene_Map) && $scene.is_a?(Scene_Map)
    return "scene" unless gt
    return "menu" if @map_menu || try { gt.menu_calling } || try { gt.in_menu } || try { gt.message_window_showing }
    # A message the game shows (Essentials' own message windows don't set message_window_showing: the counter counts them) and
    # the interpreter's own message text: the field HUD stays away while text is up, as over the GBA games.
    return "message" if message_depth > 0 || try { gt.message_text }
    return "busy" if try { gt.transition_processing } || try { gt.player_transferring }
    return "busy" if try { pbMapInterpreterRunning? } || try { $game_system.map_interpreter.running? }
    return "busy" if try { $game_player.move_route_forcing }
    nil
  end

  # The player walks the map with nothing in the way ([field_block]'s nil): the HUD's, the requests' and the SAVES tab's gate.
  def self.field_free?
    field_block.nil?
  end

  # One tick per frame. A blocking scene opened from a tick (PC) runs the game's own updates, which come back here: those
  # are not a new tick, so they return at once and the outer tick finishes.
  # How many of the game's message windows are being displayed (pbMessageDisplay, the way pbMessage and pbConfirm show text).
  def self.message_depth
    @message_depth ||= 0
  end

  # Counts the game's message displays, so the field (and the HUD over it) pauses while text is up. Prepended, not aliased: a
  # game's own alias of these methods would loop. A raise in the game's own code isn't touched; only the count is kept.
  module MessageHook
    def pbMessageDisplay(*args, &block)
      PokeDaisyCompanion.instance_variable_set(:@message_depth, PokeDaisyCompanion.message_depth + 1)
      super
    ensure
      PokeDaisyCompanion.instance_variable_set(:@message_depth, [PokeDaisyCompanion.message_depth - 1, 0].max)
    end

    def pbMessageDisplayNoSound(*args, &block)
      PokeDaisyCompanion.instance_variable_set(:@message_depth, PokeDaisyCompanion.message_depth + 1)
      super
    ensure
      PokeDaisyCompanion.instance_variable_set(:@message_depth, [PokeDaisyCompanion.message_depth - 1, 0].max)
    end
  end

  def self.hook_messages
    return if @messages_hooked
    @messages_hooked = true
    ::Object.prepend(MessageHook) if ::Object.private_method_defined?(:pbMessageDisplay) ||
                                     ::Object.method_defined?(:pbMessageDisplay)
  rescue Exception
    nil
  end

  # Whether the map is dark (what FLASH lights): the game's own flag where it has one; nil when it can't be told (the host then
  # doesn't block FLASH on it and the game answers).
  def self.dark_map?
    if defined?($game_map) && $game_map && $game_map.respond_to?(:dark)
      return !!$game_map.dark
    end
    if defined?($PokemonTemp) && $PokemonTemp && $PokemonTemp.respond_to?(:darknessSprite)
      return !$PokemonTemp.darknessSprite.nil?
    end
    if defined?(GameData::MapMetadata) && defined?($game_map) && $game_map
      md = GameData::MapMetadata.try_get($game_map.map_id)
      return !!md.dark_map if md && md.respond_to?(:dark_map)
    end
    nil
  rescue Exception
    nil
  end

  # Infinite Fusion's sprite updater writes its rate log into the game before attempting HTTP.
  # The WASI guest has neither a writable game directory nor network access. Skip that update
  # path, but leave the game's local sheets, custom sprites and fallback selection alone.
  def self.hook_fusion_offline_sprites
    return if @fusion_offline_hooked
    return unless defined?(::Susanoo) && ::Susanoo.respond_to?(:guest?) && ::Susanoo.guest?
    return unless defined?(::PIFSpriteExtracter) && ::PIFSpriteExtracter.is_a?(Class)
    return unless ::PIFSpriteExtracter.method_defined?(:download_new_spritesheet)

    wrap(::PIFSpriteExtracter, :download_new_spritesheet) { false }
    [:check_for_spritepack_update, :checkEnableSpritesDownload].each do |method|
      private_method = Object.private_method_defined?(method)
      next unless wrap(Object, method) {
        $updated_spritesheets ||= [] if method == :check_for_spritepack_update
        nil
      }
      Object.send(:private, method) if private_method
    end
    @fusion_offline_hooked = true
  end

  # Infinite Fusion downloads its settings, credits and custom-dex files into its own game folder
  # (`Data/Scripts/DownloadedSettings.rb` and the like) and opens the target with File.open before it checks that it may
  # write: a game folder the host keeps read-only (`/game` in the WASI guest, or a folder the player cannot write) answers
  # `Errno::EACCES`, which the game rescues neither (its rescue lists MKXPError and Errno::ENOENT) and which therefore ends
  # the run at its load screen. This wraps only that one write path: the download itself is untouched, and a folder that
  # refuses the write turns into the `nil` the game already reads as "not downloaded". Nothing else is skipped and the
  # folder is never made writable.
  def self.hook_fusion_readonly_downloads
    return if @fusion_readonly_downloads_hooked
    return unless Object.private_method_defined?(:download_file) || Object.method_defined?(:download_file)

    private_method = Object.private_method_defined?(:download_file)
    hooked = wrap(Object, :download_file) do |call, args, _blk|
      begin
        call.call(*args)
      rescue Errno::EACCES, Errno::EPERM, Errno::EROFS
        System.puts("companion: the game folder refused #{args.last}; the download is dropped")
        nil
      end
    end
    return unless hooked

    Object.send(:private, :download_file) if private_method
    @fusion_readonly_downloads_hooked = true
  end

  def self.tick
    return if @ticking # the nested call returns here, and leaves the flag to the outer tick
    begin
      @ticking = true
      tick_once
    ensure
      @ticking = false
    end
  end

  # A heap trail for support: the guest's own memory every ~75 seconds, the last 200 lines kept, in the engine's data
  # root. It is how the device's growth was measured (the guest's stdout does not reach logcat), and it costs one small
  # write a minute.
  MEMORY_LOG = "/data/susanoo-memory.log"
  MEMORY_LOG_EVERY = 3000

  def self.write_memory_log
    return unless guest?
    return unless (@frame % MEMORY_LOG_EVERY).zero?
    line = "f=#{@frame} mem=#{Susanoo::Guest.__memory_size} gc=#{GC.count}\n"
    old = begin
      File.read(MEMORY_LOG)
    rescue Exception
      ""
    end
    lines = old.lines.last(199)
    lines << line
    File.open(MEMORY_LOG, "w") { |f| f.print(lines.join) }
  rescue Exception
    nil
  end

  # An automatic save every couple of minutes, on the field only: the guest can still trap in a long battle, and with
  # this the game resumes from the last save instead of the player's last manual one. The game's own save is used.
  AUTO_SAVE_EVERY = 4800

  def self.auto_save
    return unless (@frame - (@auto_saved_at || 0)) >= AUTO_SAVE_EVERY
    how = save_how
    return unless how
    # The same gate the SAVE request has: never inside a battle, a menu, a message or a scene of the game's.
    return if field_block
    how == :game ? game_save : pbSave
    @auto_saved_at = @frame
    System.puts "companion: autosave at #{@frame}"
  rescue Exception
    nil
  end

  def self.tick_once
    @frame += 1
    write_memory_log
    auto_save
    # The game's own fast-forward follows the field: a battle gets it back to the game's pace (see apply_speedup).
    if @speedup_index
      fast = fast_scene?
      if fast != @speedup_fast
        @speedup_fast = fast
        apply_speedup
      end
    end
    keep_the_heap_in_hand
    hook_fusion_offline_sprites
    hook_fusion_readonly_downloads
    hook_battle
    hook_battle_entries
    hook_scene
    hook_map_menu
    hook_pad_cancel
    hook_speedup
    hook_messages
    hook_startup_load
    take_channel_pick if channel?
    take_request_tick if channel?
    return if @frame % EVERY != 0
    publish(j(snapshot(channel?)))
  rescue Exception => e
    publish(j({ "v" => VERSION, "error" => e.class.name }))
  end
end

# ---- the Reborn engine ------------------------------------------------------------------------------------------------
# Pokémon Reborn and Rejuvenation run an older Essentials rewritten by their team, not v19+: no GameData. Their data is
# one cache ($cache: pkmn, moves, items, types, abil, natures, mapdata, town_map) keyed by symbols, Pokémon are
# PokeBattle_Pokemon, the bag keeps item symbols per pocket with the counts apart, a map's encounters are hashes of
# species to [chance, min level, max level] lists. This module reads the same snapshot from there; PokeDaisyCompanion's
# readers hand over to it while [on?].
module PokeDaisyReborn
  module_function

  def try
    yield
  rescue Exception
    nil
  end

  # The game runs on it: $cache with its Pokémon data and no GameData (asked again until $cache is up).
  def on?
    return @on unless @on.nil?
    return false unless defined?($cache) && $cache
    @on = !defined?(::GameData::Species) && $cache.respond_to?(:pkmn) && $cache.respond_to?(:types)
  end

  # Types numbered by their place in $cache.types (the snapshot's ids), weak / resist / immune as the game lists them.
  def type_ids
    @type_ids ||= ($cache.types.keys.each_with_index.to_h rescue {})
  end

  def type_id(t) = t.nil? ? nil : type_ids[t]

  def type_table
    @type_table ||= try {
      $cache.types.map do |sym, td|
        ids = ->(a) { (a || []).map { |x| type_id(x) }.compact }
        { "id" => type_id(sym), "name" => td.name, "weak" => ids.(td.weak), "resist" => ids.(td.resist),
          "immune" => ids.(td.immune) }
      end
    } || []
  end

  def species_name(sp, form = 0) = try { getMonName(sp, form) } || try { $cache.pkmn[sp, form].name } || sp.to_s
  def item_name(i) = i.nil? ? nil : (try { $cache.items[i].name } || i.to_s)
  def move_data(m) = try { $cache.moves[m] }
  # Seen / caught: Rejuvenation's Pokédex answers seen? / owned?, Reborn's keeps a hash per species. nil = no Pokédex.
  def dex_marks(sp)
    dex = try { $Trainer.pokedex }
    return [nil, nil] unless dex
    seen = try { dex.seen?(sp) }
    owned = try { dex.owned?(sp) }
    if seen.nil? || owned.nil?
      d = try { dex.dexList[sp] }
      return [nil, nil] unless d
      seen = try { d[:seen?] } if seen.nil?
      owned = try { d[:owned?] } if owned.nil?
    end
    [!!seen, !!owned]
  end

  # Gender as Essentials numbers it: Rejuvenation's are letters (:M, :F, :N).
  def gender(g)
    case g.to_s
    when "0", "M" then 0
    when "1", "F" then 1
    when "" then nil
    else 2
    end
  end

  # Their natures keyed in the Gen 3 order (a Pokémon's is personalID % 25 of the keys): the place is Essentials' number.
  def nature_id(n) = try { $cache.natures.keys.index(n) }

  # The party icon as their pbPokemonIconBitmap picks it: the first file of icon<dex><f><egg>, icon<dex><egg>,
  # <species><f><egg>, <species><egg> (in lower case), iconEgg, icon000 - in Graphics/Icons (Reborn: by name) or
  # Graphics/Icons/Pokemon (Rejuvenation: by number) - a sheet with a 128 x 64 row (two frames) per form, the shiny ones
  # to the right. [x] / [y] / [w] / [h] are the row (the host starts over at the top past the end).
  def icon(p)
    form = try { p.form } || 0
    shiny = try { p.isShiny? } || false
    file = icon_file(p.species, form, try { p.isFemale? } || false, try { p.isEgg? } || false)
    file && { "file" => file, "x" => shiny ? 128 : 0, "y" => form * 64, "w" => 128, "h" => 64 }
  end

  def icon_file(sp, form = 0, female = false, egg = false)
    PokeDaisyCompanion.cached([:rbicon, sp, form, female, egg]) do
      dex = try { $cache.pkmn[sp, form].dexnum } || 0
      f = female ? "f" : ""
      e = egg ? "egg" : ""
      name = sp.to_s.downcase
      names = [format("icon%03d%s%s", dex, f, e), format("icon%03d%s", dex, e), "#{name}#{f}#{e}", "#{name}#{e}"]
      %w[Graphics/Icons/ Graphics/Icons/Pokemon/].product(names + %w[iconEgg icon000]).map(&:join)
        .find { |n| try { pbResolveBitmap(n) } }
    end
  end

  # A species' own icon, for a list of wild ones (no Pokémon made for it): its first form's, not shiny.
  def species_icon(sp)
    file = icon_file(sp)
    file && { "file" => file, "x" => 0, "y" => 0, "w" => 128, "h" => 64 }
  end

  def mon(p)
    form = try { p.form } || 0
    egg = try { p.isEgg? } || false
    {
      "name" => try { p.name },
      "species" => species_name(p.species, form),
      "dex" => try { $cache.pkmn[p.species].dexnum },
      "level" => try { p.level },
      "hp" => try { p.hp },
      "totalhp" => try { p.totalhp },
      "status" => try { p.status ? p.status.to_s : nil },
      "egg" => egg,
      "shiny" => try { p.isShiny? } || false,
      "gender" => gender(try { p.gender }),
      "fusion" => false,
      "types" => try { [p.type1, p.type2].compact.uniq.map { |t| type_id(t) } },
      "item" => item_name(try { p.item }),
      "nature" => try { $cache.natures[p.nature].name },
      "natureId" => nature_id(try { p.nature }),
      "ability" => try { $cache.abil[p.ability].name },
      "stats" => try { [p.totalhp, p.attack, p.defense, p.spatk, p.spdef, p.speed] },
      # Arrays in the stats' order already (HP, Attack, Defense, Sp. Atk, Sp. Def, Speed: their calcStats').
      "ivs" => try { p.iv[0, 6] },
      "evs" => try { p.ev[0, 6] },
      "moves" => try {
        p.moves.compact.map { |m|
          d = move_data(m.move)
          PokeDaisyCompanion.with_sym({ "name" => try { d.name } || m.move.to_s, "pp" => m.pp, "total" => try { m.totalpp },
                                        "type" => type_id(try { d.type }), "power" => try { d.basedamage } || 0 },
                                      :move, m.move)
        }
      },
      "icon" => try { icon(p) },
    }
  end

  # Their pockets by name (Settings' pbPocketNames: Items, Medicine, Poké Balls, TMs & HMs, Berries, Crystals or
  # Enhancements, Favorite Items, Key Items), each with the companion's kind: positions differ from Essentials'.
  POCKET_KINDS = [nil, "items", "medicine", "balls", "tms", "berries", "items", "items", "key"].freeze

  def bag(b)
    names = try { pbPocketNames } || []
    counts = try { b.contents } || {}
    try { b.pockets }.to_a.each_with_index.map { |pk, i|
      next nil if i == 0 || pk.nil?
      {
        "name" => names[i] || "POCKET #{i}",
        "kind" => POCKET_KINDS[i] || "items",
        "items" => pk.map { |id|
          PokeDaisyCompanion.with_sym({ "name" => item_name(id), "qty" => counts[id] || 1,
                                        "desc" => PokeDaisyCompanion.cached([:rbdesc, id]) { $cache.items[id].desc },
                                        "icon" => PokeDaisyCompanion.cached([:rbitem, id]) { pbItemIconFile(id) } },
                                      :item, id)
        },
      }
    }.compact
  end

  # Their Town Map: $cache.town_map holds each region's {name, filename} by number and a TownMapData per tile by [x, y].
  # The player's spot is the map's MapPosition, moved through a big map by MapSize as their RegionMap does. Reborn's map
  # is Essentials' own (Graphics/Pictures, a tile's sprites centred on tile * 16); Rejuvenation's its own
  # (Rejuv/RegionMap.rb: Graphics/Pictures/RegionMap, a sprite's corner at tile * 16, so a tile's middle 8 in).
  def rejuv? = defined?(::Rejuv) && ::Rejuv ? true : false
  def town_map
    md = try { $cache.mapdata[$game_map.map_id] }
    pos = md && try { md.MapPosition }
    return nil unless pos.is_a?(Array) && pos.size >= 3
    region, x, y = pos[0], pos[1], pos[2]
    size = try { md.MapSize }
    if size && size[0].to_i > 0
      w = size[0]
      h = (size[1].length * 1.0 / w).ceil
      x += ($game_player.x * w / $game_map.width).floor if w > 1
      y += ($game_player.y * h / $game_map.height).floor if h > 1
    end
    data = town_map_region(region)
    return nil unless data
    {
      "region" => region, "x" => x, "y" => y, "picture" => data[:picture], "tile" => 16, "centre" => rejuv? ? 8 : 0,
      "head" => try { pbPlayerHeadFile($Trainer.trainertype) }, "hidden" => [],
      "points" => PokeDaisyCompanion::Raw.new(data[:json]),
    }
  end

  def town_map_region(region)
    @town_maps ||= {}
    return @town_maps[region] if @town_maps.key?(region)
    @town_maps[region] = try {
      tm = $cache.town_map
      info = tm[region]
      file = info.is_a?(Hash) ? (info[:filename] || info[1]) : (info.is_a?(Array) ? info[1] : nil)
      points = tm.select { |k, v| k.is_a?(Array) && (try { v.region }.nil? || v.region == region) }.map do |k, v|
        [k[0], k[1], place_name(try { v.name }), place_name(try { v.poi })]
      end
      { picture: rejuv? && file ? "RegionMap/#{file}" : file, json: PokeDaisyCompanion.j(points) }
    }
  end

  def place_name(n)
    return nil if n.nil? || n == ""
    try { pbGetMessageFromHash(MessageTypes::PlaceNames, n) } || try { pbGetMessageFromHash(:PlaceNames, n) } || n.to_s
  end

  # The map's wild Pokémon ($PokemonEncounters' @enctypes, set up for it): the grass list the clock picks (night, day or
  # morning where the map has one, as pbEncounterType does), then the other ways, each Pokémon once with its chances
  # added up. Built once per map and time of day; the Pokédex each time.
  WAYS = [[:Cave, "Cave"], [:Water, "Water"], [:RockSmash, "RockSmash"], [:OldRod, "OldRod"], [:GoodRod, "GoodRod"],
          [:SuperRod, "SuperRod"], [:Headbutt, "HeadbuttLow"]].freeze

  def wild
    enc = defined?($PokemonEncounters) && $PokemonEncounters
    return nil unless enc && defined?(::EncounterTypes)
    tables = try { enc.instance_variable_get(:@enctypes) }
    return nil unless tables.is_a?(Array)
    et = ::EncounterTypes
    time = try { pbGetTimeNow }
    land = et::Land
    land = et::LandNight if tables[et::LandNight] && try { PBDayNight.isNight?(time) }
    land = et::LandDay if tables[et::LandDay] && try { PBDayNight.isDay?(time) }
    land = et::LandMorning if tables[et::LandMorning] && try { PBDayNight.isMorning?(time) }
    key = [try { $game_map.map_id }, land, tables.object_id]
    if key != @wild_key
      @wild_key = key
      ways = [[land, "Land"]] + WAYS.map { |c, k| [try { et.const_get(c) }, k] }
      @wild = ways.map { |t, kind| t && kind_of(kind, tables[t]) }.compact
    end
    @wild.map do |k|
      { "kind" => k[:kind], "slots" => k[:slots].map { |sl|
        seen, owned = dex_marks(sl[:id])
        sl.merge("seen" => seen, "owned" => owned).reject { |key, _| key == :id }
      } }
    end
  end

  def kind_of(kind, list)
    return nil unless list.is_a?(Hash) && !list.empty?
    by = list.map do |sp, rows|
      # Rejuvenation keys some by [species, what picks the form] ([:DEERLING, :Season]).
      sp = sp[0] if sp.is_a?(Array)
      rows = Array(rows)
      { id: sp, chance: rows.sum { |r| r[0].to_i }, min: rows.map { |r| r[1] }.min, max: rows.map { |r| r[2] || r[1] }.max }
    end
    total = by.sum { |s| s[:chance] }
    return nil if total <= 0
    slots = by.sort_by { |s| -s[:chance] }.map do |s|
      { id: s[:id], "name" => species_name(s[:id]), "min" => s[:min], "max" => s[:max],
        "percent" => (s[:chance] * 100.0 / total).round, "icon" => try { species_icon(s[:id]) } }
    end
    { kind: kind, slots: slots }
  end

  # A battler: its Pokémon as above, then what the battle changed (HP, status, types, moves and PP, stats, stages).
  STAGES = %i[ATTACK DEFENSE SPEED SPATK SPDEF ACCURACY EVASION].freeze

  def battler(b)
    out = (try { mon(b.pokemon) }) || {}
    out.merge(
      "name" => try { b.pokemon.name } || try { b.name },
      "index" => b.index,
      "partyIndex" => try { b.pokemonIndex },
      "level" => try { b.level },
      "hp" => try { b.hp },
      "totalhp" => try { b.totalhp },
      "status" => try { b.status ? b.status.to_s : nil },
      "types" => try { [b.type1, b.type2].compact.uniq.map { |t| type_id(t) } },
      "item" => item_name(try { b.item }),
      "ability" => try { $cache.abil[b.ability].name },
      "moves" => try {
        b.moves.compact.select { |m| m.move }.map { |m|
          { "name" => try { m.name } || m.move.to_s, "pp" => try { m.pp }, "total" => try { m.totalpp },
            "type" => type_id(try { m.type }), "power" => try { m.basedamage } || 0 }
        }
      },
      "battleStats" => try { [b.attack, b.defense, b.speed, b.spatk, b.spdef] },
      "stages" => try { STAGES.map { |k| b.stages[::PBStats.const_get(k)] || 0 } },
      "fainted" => try { b.isFainted? } || false,
    )
  end

  def battle(bt)
    list = try { bt.battlers } || []
    trainer = try { !bt.pbIsWild? }
    trainer = !try { bt.opponent }.nil? if trainer.nil?
    out = {
      "trainer" => trainer,
      "double" => try { bt.doublebattle } || false,
      # A single battle keeps its empty second places (no Pokémon in them).
      "player" => list.each_with_index.select { |b, i| b && i.even? && try { b.pokemon } }.map { |b, _| battler(b) },
      "foes" => list.each_with_index.select { |b, i| b && i.odd? && try { b.pokemon } }.map { |b, _| battler(b) },
      "menu" => PokeDaisyCompanion.menu,
      "menuBattler" => PokeDaisyCompanion.menu_battler,
    }
    out["foeParty"] = try { bt.pbParty(1).map { |p| p ? mon(p) : nil } } if out["trainer"]
    out
  end

  # Their battle scene: the command and fight loops call pbFrameUpdate(cw) (Essentials 19's pbUpdate), the windows are
  # "commandwindow" / "fightwindow", a fight window's cursor is setIndex, and a switch is the scene's pbSwitch (Reborn:
  # the party index) or pbSwitchPlayer (Rejuvenation: the index per battler), each after the battle's own pbCanSwitch? -
  # so a pick answers it with that same check, no party screen; refused, the game's screen opens as usual. The bag is
  # the battle's pbItemMenu (Reborn) or the scene's (Rejuvenation); Rejuvenation has a second fight menu, pbFightMenuDX.
  def can_switch?(battle, index, slot, lax)
    m = lax ? :pbCanSwitchLax? : :pbCanSwitch?
    battle.send(m, index, slot, showMessage: true)
  rescue ArgumentError
    battle.send(m, index, slot, true)
  end

  # The switch picked on the companion, if it's allowed now (a refusal is the game's own message), else nil.
  def switch_pick(battle, index, lax)
    p = PokeDaisyCompanion.pick
    return nil unless p && p[:kind] == :switch && p[:arg].is_a?(Integer)
    PokeDaisyCompanion.drop_pick
    can_switch?(battle, index, p[:arg], lax) ? p[:arg] : nil
  end
  def hook_scene
    return true if @scene_hooked
    sc = defined?(::PokeBattle_Scene) && ::PokeBattle_Scene
    return false unless sc && sc.method_defined?(:pbFrameUpdate) && sc.method_defined?(:pbCommandMenuEx)
    @scene_hooked = true
    PokeDaisyCompanion.wrap(sc, :pbFrameUpdate) do |orig, args, blk|
      r = orig.(*args, &blk)
      PokeDaisyCompanion.on_menu_update(self, args[0])
      r
    end
    { pbCommandMenuEx: "command", pbFightMenu: "fight", pbFightMenuDX: "fight", pbItemMenu: "bag" }.each do |m, kind|
      next unless sc.method_defined?(m)
      PokeDaisyCompanion.wrap(sc, m) do |orig, args, blk|
        PokeDaisyCompanion.menu_enter(kind, kind == "bag" ? PokeDaisyCompanion.menu_battler : args[0])
        orig.(*args, &blk)
      ensure
        PokeDaisyCompanion.menu = nil
      end
    end
    if sc.method_defined?(:pbSwitch) && sc.instance_method(:pbSwitch).arity.abs >= 3
      PokeDaisyCompanion.wrap(sc, :pbSwitch) do |orig, args, blk|
        slot = PokeDaisyReborn.switch_pick(@battle, args[0], args[1])
        if slot
          @battle.logSwitch(args[0], slot) rescue nil
          next slot
        end
        begin
          PokeDaisyCompanion.menu_enter("party")
          orig.(*args, &blk)
        ensure
          PokeDaisyCompanion.menu = nil
        end
      end
    end
    if sc.method_defined?(:pbSwitchPlayer)
      PokeDaisyCompanion.wrap(sc, :pbSwitchPlayer) do |orig, args, blk|
        indices = args[0]
        if indices.is_a?(Array) && indices.length == 1
          slot = PokeDaisyReborn.switch_pick(@battle, indices[0], args[1])
          next({ indices[0] => slot }) if slot
        end
        begin
          PokeDaisyCompanion.menu_enter("party")
          orig.(*args, &blk)
        ensure
          PokeDaisyCompanion.menu = nil
        end
      end
    end
    if defined?(::PokeBattle_Battle) && ::PokeBattle_Battle.method_defined?(:pbItemMenu) && !sc.method_defined?(:pbItemMenu)
      PokeDaisyCompanion.wrap(::PokeBattle_Battle, :pbItemMenu) do |orig, args, blk|
        PokeDaisyCompanion.menu_enter("bag")
        orig.(*args, &blk)
      ensure
        PokeDaisyCompanion.menu = nil
      end
    end
    true
  end
end

# Essentials v16 / v17 and the forks on them (the Spanish BES: GS Vitro): everything numbered - species, moves, items,
# types, natures, abilities - and named through PBSpecies / PBMoves / PBItems ... (pbGetMessage on the game's own
# messages, so in the game's language). The Pokémon, battle and scene classes are the ones the Reborn engine grew from,
# so the battle buttons go through PokeDaisyReborn.hook_scene.
module PokeDaisyClassic
  module_function

  def try
    yield
  rescue Exception
    nil
  end

  def on?
    return @on unless @on.nil?
    return false unless defined?(::PBSpecies) && defined?(::PokeBattle_Pokemon) && defined?(::PBTypes)
    @on = !defined?(::GameData::Species) && !PokeDaisyReborn.on?
  end

  # Their stats' order (PBStats): HP, Attack, Defense, Speed, Sp. Atk, Sp. Def; the snapshot's is HP, Attack, Defense,
  # Sp. Atk, Sp. Def, Speed.
  STAT_ORDER = [0, 1, 2, 4, 5, 3].freeze
  STATUSES = [nil, "SLEEP", "POISON", "BURN", "PARALYSIS", "FROZEN"].freeze

  def status(s) = s.is_a?(Integer) ? STATUSES[s] : (s ? s.to_s : nil)
  def stats(a) = a.is_a?(Array) && a.size >= 6 ? STAT_ORDER.map { |i| a[i] } : nil

  # A type is its number; QMARKS and the like (pseudo types) are left out of the table.
  def type_id(t) = t.is_a?(Integer) && t >= 0 ? t : nil

  def type_table
    @type_table ||= try {
      (0..::PBTypes.maxValue).filter_map do |t|
        next nil if try { ::PBTypes.isPseudoType?(t) }
        name = try { ::PBTypes.getName(t) }
        next nil if name.nil? || name == ""
        by = ->(m) { (0..::PBTypes.maxValue).select { |a| !try { ::PBTypes.isPseudoType?(a) } && try { ::PBTypes.getEffectiveness(a, t) } == m } }
        { "id" => t, "name" => name, "weak" => by.(4), "resist" => by.(1), "immune" => by.(0) }
      end
    } || []
  end

  def species_name(sp) = try { ::PBSpecies.getName(sp) } || sp.to_s
  def item_name(i) = i.nil? || i == 0 ? nil : (try { ::PBItems.getName(i) } || i.to_s)
  def move_name(m) = try { ::PBMoves.getName(m) } || m.to_s
  def move_data(m) = try { ::PBMoveData.new(m) }

  # Seen / caught: $Trainer.seen / owned, an entry per species.
  def dex_marks(sp)
    t = defined?($Trainer) && $Trainer
    return [nil, nil] unless t
    seen = try { t.seen } || try { t.instance_variable_get(:@seen) }
    owned = try { t.owned } || try { t.instance_variable_get(:@owned) }
    return [nil, nil] unless seen.is_a?(Array) && owned.is_a?(Array)
    [!!seen[sp], !!owned[sp]]
  end

  # The party icon the game draws (pbPokemonIconFile: form, gender, shiny and egg are in the file's name), a 128 x 64
  # sheet of two frames.
  def icon(p)
    key = [:clicon, p.species, try { p.form }, try { p.isFemale? }, try { p.isShiny? }, try { p.isEgg? }]
    file = PokeDaisyCompanion.cached(key) { pbPokemonIconFile(p) }
    file && { "file" => file, "x" => 0, "y" => 0, "w" => 128, "h" => 64 }
  end

  def species_icon(sp)
    file = PokeDaisyCompanion.cached([:clicon, sp]) { pbCheckPokemonIconFiles([sp, false, false, 0, false], false) }
    file && { "file" => file, "x" => 0, "y" => 0, "w" => 128, "h" => 64 }
  end

  def move(m)
    id = try { m.id }
    return nil if id.nil? || id == 0
    d = move_data(id)
    { "name" => move_name(id), "pp" => try { m.pp }, "total" => try { m.totalpp },
      "type" => type_id(try { d.type }), "power" => try { d.basedamage } || 0 }
  end

  def mon(p)
    {
      "name" => try { p.name },
      "species" => species_name(p.species),
      "dex" => p.species,
      "level" => try { p.level },
      "hp" => try { p.hp },
      "totalhp" => try { p.totalhp },
      "status" => status(try { p.status }),
      "egg" => try { p.isEgg? } || false,
      "shiny" => try { p.isShiny? } || false,
      "gender" => try { p.gender },
      "fusion" => false,
      "types" => try { [p.type1, p.type2].uniq.filter_map { |t| type_id(t) } },
      "item" => item_name(try { p.item }),
      "nature" => try { ::PBNatures.getName(p.nature) },
      "natureId" => try { p.nature },
      "ability" => try { ::PBAbilities.getName(p.ability) },
      "stats" => try { [p.totalhp, p.attack, p.defense, p.spatk, p.spdef, p.speed] },
      "ivs" => stats(try { p.iv }),
      "evs" => stats(try { p.ev }),
      "moves" => try { p.moves.filter_map { |m| move(m) } },
      "icon" => try { icon(p) },
    }
  end

  # Their pockets (Settings' pbPocketNames, the game's words); Essentials' first five and its eighth (Key Items) are the
  # same in every v16 / v17 game, the rest (Mail, Battle Items, a fork's own) count as items.
  POCKET_KINDS = [nil, "items", "medicine", "balls", "tms", "berries", "items", "items", "key"].freeze

  def bag(b)
    names = try { pbPocketNames } || []
    try { b.pockets }.to_a.each_with_index.map { |pk, i|
      next nil if i == 0 || !pk.is_a?(Array)
      {
        "name" => names[i] || "POCKET #{i}",
        "kind" => POCKET_KINDS[i] || "items",
        "items" => pk.filter_map { |e|
          id, qty = e.is_a?(Array) ? e : [e, 1]
          next nil if id.nil? || id == 0
          { "name" => item_name(id), "qty" => qty,
            "desc" => PokeDaisyCompanion.cached([:cldesc, id]) { pbGetMessage(MessageTypes::ItemDescriptions, id) },
            "icon" => PokeDaisyCompanion.cached([:clitem, id]) { pbItemIconFile(id) } }
        },
      }
    }.compact
  end

  # The Town Map: Data/townmap.dat, a region per entry ([name, picture, points]; a point is [x, y, name, poi, ...]) and
  # the map's MapPosition / MapSize from its metadata. The sprites sit on a tile's middle (tile * 16 + 8).
  def town_map
    pos = try { pbGetMetadata($game_map.map_id, MetadataMapPosition) }
    return nil unless pos.is_a?(Array) && pos.size >= 3
    region, x, y = pos[0], pos[1], pos[2]
    size = try { pbGetMetadata($game_map.map_id, MetadataMapSize) }
    if size.is_a?(Array) && size[0].to_i > 0
      w = size[0]
      h = (size[1].to_s.length * 1.0 / w).ceil
      x += ($game_player.x * w / $game_map.width).floor if w > 1
      y += ($game_player.y * h / $game_map.height).floor if h > 1
    end
    data = town_map_region(region)
    return nil unless data
    {
      "region" => region, "x" => x, "y" => y, "picture" => data[:picture], "tile" => 16, "centre" => 8,
      "head" => head, "hidden" => [], "points" => PokeDaisyCompanion::Raw.new(data[:json]),
    }
  end

  # The player's head on it: Essentials' pbPlayerHeadFile, else what the older map screens draw - mapPlayer<type, 3
  # digits> (v15 / v16's own, Pokemon Insurgence) or one picture for everyone (GS Vitro's Graphics/Pictures/mapPlayer).
  # Remembered only once found (a miss is asked again: the game's file lookups may not be ready on the first snapshot).
  def head
    type = try { $Trainer.trainertype }
    @heads ||= {}
    return @heads[type] if @heads[type]
    files = [try { pbPlayerHeadFile(type) }]
    files << format("Graphics/Pictures/mapPlayer%03d", type) if type.is_a?(Integer)
    # Games that number their heads by the player's look, not the trainer type (Pokemon Insurgence: type 2, heads 000 /
    # 001): the player's id, then their gender, then the first head.
    [try { $PokemonGlobal.playerID }, try { $Trainer.gender }, 0].each do |n|
      files << format("Graphics/Pictures/mapPlayer%03d", n) if n.is_a?(Integer)
    end
    files << "Graphics/Pictures/mapPlayer"
    found = files.compact.find { |f| try { pbResolveBitmap(f) } }
    @heads[type] = found if found
    found
  end

  def town_map_region(region)
    @town_maps ||= {}
    return @town_maps[region] if @town_maps.key?(region)
    @town_maps[region] = try {
      r = load_data("Data/townmap.dat")[region]
      points = (r[2] || []).map { |pt| [pt[0], pt[1], place_name(pt[2]), place_name(pt[3])] }
      { picture: r[1], json: PokeDaisyCompanion.j(points) }
    }
  end

  def place_name(n)
    return nil if n.nil? || n == ""
    try { _INTL(n) } || n.to_s
  end

  # The map's wild Pokémon: $PokemonEncounters' @enctypes holds a list per way to meet them, a [species, min, max] per
  # slot, with EncounterTypes::EnctypeChances giving each slot's odds; the grass list the clock picks as
  # pbEncounterType does. Each Pokémon once, its slots' odds added up; built once per map and time of day.
  WAYS = [[:Cave, "Cave"], [:Water, "Water"], [:RockSmash, "RockSmash"], [:OldRod, "OldRod"], [:GoodRod, "GoodRod"],
          [:SuperRod, "SuperRod"], [:HeadbuttLow, "HeadbuttLow"], [:HeadbuttHigh, "HeadbuttHigh"]].freeze

  def wild
    enc = defined?($PokemonEncounters) && $PokemonEncounters
    return nil unless enc && defined?(::EncounterTypes)
    tables = try { enc.instance_variable_get(:@enctypes) }
    return nil unless tables.is_a?(Array)
    et = ::EncounterTypes
    time = try { pbGetTimeNow }
    land = et::Land
    land = et::LandNight if tables[et::LandNight] && try { PBDayNight.isNight?(time) }
    land = et::LandDay if tables[et::LandDay] && try { PBDayNight.isDay?(time) }
    land = et::LandMorning if tables[et::LandMorning] && try { PBDayNight.isMorning?(time) }
    key = [try { $game_map.map_id }, land, tables.object_id]
    if key != @wild_key
      @wild_key = key
      ways = [[land, "Land"]] + WAYS.map { |c, k| [try { et.const_get(c) }, k] }
      @wild = ways.filter_map { |t, kind| t && kind_of(kind, tables[t], try { et::EnctypeChances[t] }) }
    end
    @wild.map do |k|
      { "kind" => k[:kind], "slots" => k[:slots].map { |sl|
        seen, owned = dex_marks(sl[:id])
        sl.merge("seen" => seen, "owned" => owned).reject { |key, _| key == :id }
      } }
    end
  end

  def kind_of(kind, list, chances)
    return nil unless list.is_a?(Array) && !list.empty? && chances.is_a?(Array)
    by = {}
    list.each_with_index do |row, i|
      next unless row.is_a?(Array) && row[0].is_a?(Integer) && row[0] > 0
      s = (by[row[0]] ||= { id: row[0], chance: 0, min: row[1], max: row[2] || row[1] })
      s[:chance] += chances[i].to_i
      s[:min] = [s[:min], row[1]].min
      s[:max] = [s[:max], row[2] || row[1]].max
    end
    total = by.values.sum { |s| s[:chance] }
    return nil if total <= 0
    slots = by.values.sort_by { |s| -s[:chance] }.map do |s|
      { id: s[:id], "name" => species_name(s[:id]), "min" => s[:min], "max" => s[:max],
        "percent" => (s[:chance] * 100.0 / total).round, "icon" => try { species_icon(s[:id]) } }
    end
    { kind: kind, slots: slots }
  end

  STAGES = %i[ATTACK DEFENSE SPEED SPATK SPDEF ACCURACY EVASION].freeze

  def battler(b)
    out = (try { mon(b.pokemon) }) || {}
    out.merge(
      "name" => try { b.pokemon.name } || try { b.name },
      "index" => b.index,
      "partyIndex" => try { b.pokemonIndex },
      "level" => try { b.level },
      "hp" => try { b.hp },
      "totalhp" => try { b.totalhp },
      "status" => status(try { b.status }),
      "types" => try { [b.type1, b.type2].uniq.filter_map { |t| type_id(t) } },
      "item" => item_name(try { b.item }),
      "ability" => try { ::PBAbilities.getName(b.ability) },
      "moves" => try {
        b.moves.filter_map { |m|
          next nil unless try { m.id }.to_i > 0
          PokeDaisyCompanion.with_sym({ "name" => try { m.name } || move_name(m.id), "pp" => try { m.pp },
                                        "total" => try { m.totalpp }, "type" => type_id(try { m.type }),
                                        "power" => try { m.basedamage } || 0 }, :move, try { m.id })
        }
      },
      "battleStats" => try { [b.attack, b.defense, b.speed, b.spatk, b.spdef] },
      "stages" => try { STAGES.map { |k| b.stages[::PBStats.const_get(k)] || 0 } },
      "fainted" => try { b.isFainted? } || false,
    )
  end

  def battle(bt)
    list = try { bt.battlers } || []
    trainer = !try { bt.opponent }.nil?
    out = {
      "trainer" => trainer,
      "double" => try { bt.doublebattle } || false,
      "player" => list.each_with_index.select { |b, i| b && i.even? && try { b.pokemon } }.map { |b, _| battler(b) },
      "foes" => list.each_with_index.select { |b, i| b && i.odd? && try { b.pokemon } }.map { |b, _| battler(b) },
      "menu" => PokeDaisyCompanion.menu,
      "menuBattler" => PokeDaisyCompanion.menu_battler,
    }
    out["foeParty"] = try { bt.pbParty(1).map { |p| p ? mon(p) : nil } } if trainer
    out
  end
end

# EXPAND (PokeDaisyWide): the field drawn past the game's own 4:3 picture, to the screen's aspect.
#
# The app asks for it through REQUEST_EXPAND (and writes the aspect to ASPECT_FILE, so a game starts wide):
# - the screen the game asks for (Graphics.resize_screen, or its own size) is made wider by a margin each side, at the
#   game's own height, while Graphics.width keeps answering the game's own width, so every layout stays the game's;
# - everything the game puts on the screen is moved right by that margin (viewports, and the sprites and windows that
#   have none), so menus, text boxes and battles sit in the middle as before;
# - the map's own viewports (Spriteset_Map's: tiles, characters, fog, weather, pictures, the screen's tone) alone are
#   opened to the whole width, their contents moved by the same margin, and the map renderer is made for the whole
#   width, so the player stays in the middle with more of the map round them.
# The class wrappers go on top of the game's own methods, so they wait for the first frame with a margin (every one of
# the game's scripts has run by then), and cost nothing while EXPAND is off. A change while the map is up makes the
# map's sprites again at the new width. Nothing here writes game state.
module PokeDaisyWide
  # The screen's aspect when EXPAND is on as the game starts: the app writes it to ASPECT_FILE in the engine's data
  # folder (the preload's text stays the same either way, so a state's identity doesn't change with EXPAND).
  ASPECT_FILE = "/data/pokedaisy-wide.txt"
  WIDE_ASPECT = begin
    a = File.exist?(ASPECT_FILE) ? File.read(ASPECT_FILE).to_f : 0.0
    a > 1.0 ? a : nil
  rescue StandardError
    nil
  end
  # A game's own native tilemap (older Essentials) draws a fixed 22 columns of 32 px (21 tiles always covered); newer
  # Essentials' TilemapRenderer (Infinite Fusion) sizes its own grid and isn't held to it.
  NATIVE_TILEMAP_W = 21 * 32

  @m = 0
  @full_scope = 0
  @aspect = WIDE_ASPECT
  class << self
    attr_reader :m, :base_w, :base_h, :full_w, :aspect

    # Graphics.width inside the block: the whole wide screen (a map renderer sizing its tile grid, the game setting its
    # map viewports each frame), not the game's.
    def full_width
      @full_scope += 1
      yield
    ensure
      @full_scope -= 1
    end

    def width_now
      full_now? ? full_w : @base_w
    end

    def full_now?
      @full_scope > 0 && @m > 0
    end

    # Essentials' SpriteResizer (Reborn, Rejuvenation, Insurgence) replaces Viewport#initialize and Sprite#x; there the
    # margin goes in where it writes the real position.
    def resizer?
      ::Viewport.private_method_defined?(:_recteq_SpriteResizer) || ::Viewport.method_defined?(:_recteq_SpriteResizer)
    end

    # The game's own size -> the wide one: @m pixels added each side, the whole width even.
    def size_for(w, h)
      @base_w = w
      @base_h = h
      full = @aspect ? ((h * @aspect).round / 2) * 2 : w
      # Before the game's scripts load nothing tells which map renderer it has: the native limit is put in once they ran.
      full = [full, NATIVE_TILEMAP_W].min if @aspect && @scripts_ran && !defined?(::TilemapRenderer)
      @m = full > w ? (full - w) / 2 : 0
      @full_w = w + 2 * @m
    end

    # The game's own size (what it asked for last, or the screen's before any margin).
    def own_size
      [@base_w || ::Graphics.pd_wide_width, @base_h || ::Graphics.height]
    end

    # EXPAND on (the screen's aspect) or off (nil): the screen resized at once, the map's sprites made again next frame.
    def aspect=(a)
      raise NotImplementedError, "no resizable screen" unless ::Graphics.respond_to?(:pd_wide_resize)
      a = a && a > 1.0 ? a.round(3) : nil
      return if a.nil? && @aspect.nil? && @m == 0
      return if a == (@aspect && @aspect.round(3)) && @base_w
      @aspect = a
      w, h = own_size
      size_for(w, h)
      ::Graphics.pd_wide_resize(@full_w, @base_h)
      @rebuild = true
    end

    # After every frame (Susanoo's after-update hook): the wrappers once a margin is wanted, the map's sprites made again
    # after a change.
    def after_update
      return unless ::Graphics.respond_to?(:pd_wide_resize)
      unless @scripts_ran
        # The first frame: the game's scripts have run, so its map renderer is known (see size_for).
        @scripts_ran = true
        if @m > 0 && !defined?(::TilemapRenderer) && @full_w > NATIVE_TILEMAP_W
          size_for(@base_w, @base_h)
          ::Graphics.pd_wide_resize(@full_w, @base_h)
        end
      end
      if @m > 0
        install
        map_ready
      end
      return unless @rebuild
      @rebuild = false
      rebuild_map
    end

    # The map's renderer and spritesets made again at the screen's new width (Scene_Map's own create/dispose).
    def rebuild_map
      sc = $scene
      return unless defined?(::Scene_Map) && sc.is_a?(::Scene_Map)
      return unless sc.respond_to?(:createSpritesets) && sc.respond_to?(:disposeSpritesets)
      # The spritesets first: their dispose takes their tilesets off the renderer.
      sc.disposeSpritesets
      renderer = sc.instance_variable_get(:@map_renderer)
      if renderer && !renderer.disposed?
        renderer.dispose
        sc.instance_variable_set(:@map_renderer, nil)
      end
      sc.createSpritesets
      reset_map_viewports
    rescue Exception => e
      System.puts("pokedaisy wide: rebuild: #{e.class}: #{e.message}") if defined?(::System) && ::System.respond_to?(:puts)
    end

    # The map's class viewports (made once, as the scripts load) back to the game's own when the margin is gone.
    def reset_map_viewports
      return if @m > 0 || !defined?(::Spriteset_Map)
      ::Spriteset_Map.class_variables.each do |cv|
        v = ::Spriteset_Map.class_variable_get(cv)
        close_map(v) if v.is_a?(::Viewport)
      end
    end

    # The first frame with a margin: the game's scripts have all run, so these go on top of its own.
    def install
      return if @installed
      @installed = true
      ::Graphics.singleton_class.class_eval do
        alias_method :pd_wide_game_width, :width
        def width
          PokeDaisyWide.full_now? ? PokeDaisyWide.full_w : pd_wide_game_width
        end
      end
      if resizer?
        ::Viewport.class_eval do
          alias_method :pd_wide_real_rect=, :_recteq_SpriteResizer
          def _recteq_SpriteResizer(r)
            m = PokeDaisyWide.m
            self.pd_wide_real_rect = m > 0 && !@pd_wide_open ? Rect.new(r.x + m, r.y, r.width, r.height) : r
          end
        end
        ::Sprite.class_eval do
          alias_method :pd_wide_real_x=, :_xeq_SpriteResizer
          def _xeq_SpriteResizer(v)
            self.pd_wide_real_x = viewport || PokeDaisyWide.m <= 0 ? v : v + PokeDaisyWide.m
          end

          alias_method :pd_wide_rinit, :initialize
          def initialize(*a)
            pd_wide_rinit(*a)
            self.x = x if !viewport && PokeDaisyWide.m > 0
          end
        end
        install_window
        return
      end
      ::Viewport.class_eval do
        alias_method :pd_wide_vinit, :initialize
        def initialize(*a)
          m = PokeDaisyWide.m
          if m > 0
            if a.size == 4 then a = [a[0] + m, a[1], a[2], a[3]]
            elsif a.size == 1 && a[0].is_a?(Rect) then a = [Rect.new(a[0].x + m, a[0].y, a[0].width, a[0].height)]
            end
          end
          pd_wide_vinit(*a)
        end
      end
      install_window(::Sprite)
    end

    # The screen's own windows and sprites without a viewport: moved by the margin they were made with.
    def install_window(*more)
      ([::Window] + more).each do |k|
        k.class_eval do
          alias_method :pd_raw_x, :x
          alias_method :pd_raw_x=, :x=
          alias_method :pd_wide_init, :initialize
          def initialize(*a)
            pd_wide_init(*a)
            self.pd_raw_x = pd_raw_x + PokeDaisyWide.m if !viewport && PokeDaisyWide.m > 0
          end

          def x
            v = pd_raw_x
            viewport ? v : v - PokeDaisyWide.m
          end

          def x=(v)
            self.pd_raw_x = viewport ? v : v + PokeDaisyWide.m
          end
        end
      end
    end

    # Essentials' LargePlane (fog, panoramas, menu backdrops): drawn over the whole wide screen, tiled to match.
    def large_plane
      ::LargePlane.class_eval do
        alias_method :pd_wide_lp_refresh, :refresh
        def refresh
          m = PokeDaisyWide.m
          return pd_wide_lp_refresh if m <= 0 || @__sprite.nil? || @__sprite.disposed?
          @__ox = (@__ox || 0) - m
          begin
            PokeDaisyWide.full_width { pd_wide_lp_refresh }
          ensure
            @__ox += m
          end
          @__sprite.x = -m
        end
      end
    end

    # Spriteset_Map is the game's: wrapped once it exists, its viewports put in place after each of its updates.
    def map_ready
      return if @map_done || !defined?(::Spriteset_Map)
      @map_done = true
      ::Spriteset_Map.class_eval do
        alias_method :pd_wide_sinit, :initialize
        def initialize(*a)
          PokeDaisyWide.full_width { pd_wide_sinit(*a) }
          PokeDaisyWide.open_spriteset(self)
        end

        alias_method :pd_wide_update, :update
        def update(*a)
          return pd_wide_update(*a) if PokeDaisyWide.m <= 0
          r = PokeDaisyWide.full_width { pd_wide_update(*a) }
          PokeDaisyWide.open_spriteset(self)
          r
        end
      end
      tilemap_renderer if defined?(::TilemapRenderer)
      large_plane if defined?(::LargePlane)
    end

    # Newer Essentials' TilemapRenderer: made for the whole wide screen, run with the camera a margin further left and
    # its tiles put back by that margin (the map's viewport moves them on by it, as the characters).
    def tilemap_renderer
      ::TilemapRenderer.class_eval do
        alias_method :pd_wide_rinit, :initialize
        def initialize(*a)
          PokeDaisyWide.full_width { pd_wide_rinit(*a) }
        end

        alias_method :pd_wide_rupdate, :update
        def update(*a)
          d = PokeDaisyWide.m * Game_Map::X_SUBPIXELS
          return pd_wide_rupdate(*a) if d <= 0
          maps = ($MapFactory.maps rescue nil) || [$game_map]
          maps = maps.compact.select { |mp| mp.instance_variable_defined?(:@display_x) }
          maps.each { |mp| mp.instance_variable_set(:@display_x, mp.instance_variable_get(:@display_x) - d) }
          begin
            pd_wide_rupdate(*a)
          ensure
            maps.each { |mp| mp.instance_variable_set(:@display_x, mp.instance_variable_get(:@display_x) + d) }
          end
        end

        # The tiles put back by the margin through the renderer's own pixel offset (tile.x = column * 32 - offset), kept
        # with the margin in it between frames and compared without it, so a still camera stays still. One call a frame
        # rather than one per tile: the tile loop is the map's heaviest Ruby.
        if private_method_defined?(:check_if_screen_moved) || method_defined?(:check_if_screen_moved)
          alias_method :pd_wide_moved, :check_if_screen_moved
          def check_if_screen_moved(*a)
            m = PokeDaisyWide.m
            had = @pd_wide_px || 0
            @pixel_offset_x -= had if @pixel_offset_x
            r = pd_wide_moved(*a)
            @pixel_offset_x += m if @pixel_offset_x
            @pd_wide_px = m
            # The margin changed (EXPAND on or off): every tile's x moves.
            @screen_moved = true if had != m
            r
          end
        else
          alias_method :pd_wide_rcoords, :refresh_tile_coordinates
          def refresh_tile_coordinates(tile, *a)
            r = pd_wide_rcoords(tile, *a)
            tile.x -= PokeDaisyWide.m
            r
          end
        end
      end
    end

    # Every viewport a map spriteset has: over the whole width, their contents where the game put them.
    def open_spriteset(ss)
      return if @m <= 0
      ss.instance_variables.each do |iv|
        v = ss.instance_variable_get(iv)
        open_map(v) if v.is_a?(Viewport)
      end
      k = ss.class
      k.class_variables.each do |cv|
        v = k.class_variable_get(cv)
        open_map(v) if v.is_a?(Viewport)
      end
    end

    # A map viewport over the whole width, its contents moved by the margin. The game's own ox is the one this didn't
    # set last.
    def open_map(v)
      return if @m <= 0 || v.nil? || v.disposed?
      r = v.rect
      w = @full_w
      if v.respond_to?(:pd_wide_real_rect=)
        v.instance_variable_set(:@pd_wide_open, true)
        real = v.send(:_rect_ViewportResizer)
        v.pd_wide_real_rect = Rect.new(0, real.y, w, real.height) if real.x != 0 || real.width != w
      else
        v.rect = Rect.new(0, r.y, w, r.height) if r.x != 0 || r.width != w
      end
      own = v.ox
      own = v.instance_variable_get(:@pd_wide_own) if own == v.instance_variable_get(:@pd_wide_set)
      set = own - @m
      v.ox = set
      v.instance_variable_set(:@pd_wide_own, own)
      v.instance_variable_set(:@pd_wide_set, set)
    end

    # A map viewport this opened, back to the game's own width and ox.
    def close_map(v)
      return if v.nil? || v.disposed? || !v.instance_variable_defined?(:@pd_wide_set)
      r = v.rect
      if v.respond_to?(:pd_wide_real_rect=)
        v.instance_variable_set(:@pd_wide_open, false)
        v.pd_wide_real_rect = Rect.new(0, r.y, @base_w, r.height)
      else
        v.rect = Rect.new(0, r.y, @base_w, r.height)
      end
      v.ox = v.instance_variable_get(:@pd_wide_own) if v.ox == v.instance_variable_get(:@pd_wide_set)
      v.remove_instance_variable(:@pd_wide_own)
      v.remove_instance_variable(:@pd_wide_set)
    end
  end
end

module Graphics
  class << self
    # Only on an engine with a resizable screen (the fixture runners' Graphics has none).
    if !method_defined?(:pd_wide_resize) && method_defined?(:resize_screen) && method_defined?(:width) &&
       method_defined?(:snap_to_bitmap)
      alias_method :pd_wide_width, :width
      alias_method :pd_wide_resize, :resize_screen
      alias_method :pd_wide_snap, :snap_to_bitmap

      def resize_screen(w, h)
        PokeDaisyWide.size_for(w.to_i, h.to_i)
        pd_wide_resize(PokeDaisyWide.full_w, PokeDaisyWide.base_h)
      end

      # A window resize makes the core send that size as its picture: the wide size is put back after it.
      if method_defined?(:resize_window)
        alias_method :pd_wide_resize_window, :resize_window
        def resize_window(*a)
          r = pd_wide_resize_window(*a)
          pd_wide_resize(PokeDaisyWide.full_w, PokeDaisyWide.base_h) if PokeDaisyWide.m > 0
          r
        end
      end

      def width
        PokeDaisyWide.width_now || pd_wide_width
      end

      # The game's own picture, as the game would have it (its transitions put it back at x 0).
      def snap_to_bitmap(*a)
        b = pd_wide_snap(*a)
        m = PokeDaisyWide.m
        return b if m <= 0 || b.width <= PokeDaisyWide.base_w
        c = Bitmap.new(PokeDaisyWide.base_w, b.height)
        c.blt(0, 0, b, Rect.new(m, 0, PokeDaisyWide.base_w, b.height))
        b.dispose
        c
      end
    end
  end
end

# A game that starts wide (the app wrote ASPECT_FILE) and never asks for a size: its own made wide now.
if PokeDaisyWide.aspect && !PokeDaisyWide.base_w && Graphics.respond_to?(:pd_wide_resize)
  Graphics.resize_screen(Graphics.pd_wide_width, Graphics.height)
end

module Graphics
  # Susanoo's native hook keeps the Ruby wrapper out of a WASI frame boundary.
  # Other hosts (including the Ruby fixture runner) retain the alias fallback.
  if respond_to?(:__susanoo_after_update)
    __susanoo_after_update do
      PokeDaisyCompanion.tick
      PokeDaisyWide.after_update
    end
  else
    class << self
      unless method_defined?(:__pokedaisy_update)
        alias_method :__pokedaisy_update, :update
        def update(*args)
          r = __pokedaisy_update(*args)
          PokeDaisyCompanion.tick
          PokeDaisyWide.after_update
          r
        end
      end
    end
  end
end

# A pick's press (PokeDaisyCompanion.press): the game's next check of that button reads it as pressed, once.
module Input
  class << self
    unless method_defined?(:__pokedaisy_trigger)
      alias_method :__pokedaisy_trigger, :trigger?
      def trigger?(button)
        return true if PokeDaisyCompanion.take_press(button)
        __pokedaisy_trigger(button)
      end
    end
  end
end
