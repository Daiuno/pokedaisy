# check_field_actions_taker.rb - checks the preload's field-action requests with stubs: FLY (4), FLASH (5), REPEL (6), BIKE (7),
# ROD (8) (linux/pc_games/pokedaisy_companion.rb, PokeDaisyCompanion.take_request_tick). HEAL and PC are in
# scripts/check_field_requests_taker.rb; SAVE in scripts/check_save_now_taker.rb.
# Codes: 0 OK, -1 NOT_NOW (off the field, or the game can't here), -2 UNSUPPORTED (no routine / item), -3 FAILED (raised).
#
#   ruby scripts/check_field_actions_taker.rb linux/pc_games/pokedaisy_companion.rb
#   (no Ruby on PATH: nix shell nixpkgs#ruby -c ruby ...)
#
# Exit 0 when all pass. Plain Ruby, no game and no device.
preload = ARGV[0]
$fail = 0
def check(name, ok)
  puts(ok ? "ok   #{name}" : "FAIL #{name}")
  $fail += 1 unless ok
end

module Graphics
  class << self
    def frame_count = @n ||= 0
    def frame_rate = 60
    def update(*) = (@n = frame_count + 1)
  end
end
# The engine's own stdout (System.puts is mkxp-z's; a refused request logs one line through it).
module System
  def self.puts(*) = nil
end

module Input
  def self.trigger?(_button) = false
end

module SusanooCompanionChannel
  PROTOCOL = 1
  class << self
    attr_accessor :queue, :answers
    def protocol = PROTOCOL
    def publish(*) = true
    def take_action(*) = nil
    def take_request = @queue.shift
    def answer_request(id, code)
      (@answers ||= []) << [id, code]
      true
    end
  end
  self.queue = []
  self.answers = []
end

class Scene_Map; end
class GameTempStub; end
$scene = Scene_Map.new
$game_temp = GameTempStub.new

# The bag: items the player owns (symbol => count).
class BagStub
  def pbQuantity(item) = ($bag_items[item] || 0)
  def quantity(item) = ($bag_items[item] || 0)
  def pbDeleteItem(item, n) = nil
end
$bag_items = {}
$PokemonBag = BagStub.new
$bag = BagStub.new
def pbQuantity(item) = ($bag_items[item] || 0)
def pbConsumeItem(item) = ($bag_items[item] = [($bag_items[item] || 0) - 1, 0].max)

# The game's objects the field actions read.
class MonStub
  def initialize(moves) = (@moves = moves)
  def egg? = false
  def moves = @moves.map { |m| MonStubMove.new(m) }
  def name = "Mon"
end
class MonStubMove
  def initialize(id) = (@id = id)
  attr_reader :id
end
class TrainerStub
  def initialize(moves = []) = (@party = moves.map { |m| MonStub.new(m) })
  attr_accessor :party
end
class GlobalStub
  attr_accessor :repel, :bicycle, :flydata
end
class PlayerStub
  def initialize(fish) = (@fish = fish)
  def pbFacingTerrainTag = TerrainStub.new(@fish)
end
class TerrainStub
  def initialize(fish) = (@fish = fish)
  def can_fish = @fish
end
class GameMapStub
  def map_id = 1
  def passable?(*) = true
end
$PokemonGlobal = GlobalStub.new
$Trainer = TrainerStub.new([[:FLY], [:FLASH]])
$game_player = PlayerStub.new(true)
$game_map = GameMapStub.new
$PokemonTemp = GlobalStub.new

load preload
P = PokeDaisyCompanion

def one(request, arg = 0)
  SusanooCompanionChannel.answers = []
  SusanooCompanionChannel.queue = [[7, request, arg]]
  P.take_request_tick
  SusanooCompanionChannel.answers.first
end

def clear_routines!
  %i[pbFly pbBetterRegionMap pbUseHiddenMove pbCanUseHiddenMove? pbRepel pbMountBike pbDismountBike pbCanUseBike? pbFishing].each do |m|
    Object.send(:remove_method, m) if Object.private_method_defined?(m) || Object.method_defined?(m)
  rescue NameError
  end
end

# ---- FLY ----
$fly_opened = 0
$fly_dest = [5, 10, 20]
def pbFly(_move, _pkmn) = ($fly_opened += 1)
def pbBetterRegionMap(*_args) = $fly_dest
def pbUseHiddenMove(_p, move) = (move == :FLY ? pbFly(:FLY, nil) : ($used = move))
def pbCanUseHiddenMove?(_p, _move, _show = true) = true
check "FLY with a flying mon and the game's map: answers 0", one(4) == [7, 0]
check "FLY opened the game's map and flew", $fly_opened == 1
check "FLY: the answer came before the map opened", begin
  ok = true
  def pbBetterRegionMap(*_args)
    ok &&= SusanooCompanionChannel.answers == [[7, 0]]
    $fly_dest
  end
  one(4)
  ok
end
$fly_dest = nil # the player cancelled the map
check "FLY cancelled in the game's map: answered 0 first, nothing flown", one(4) == [7, 0]
$fly_dest = [5, 10, 20]
$Trainer.party = [MonStub.new([:FLASH])] # no flying mon
check "FLY without a Pokémon that knows it: -2 (UNSUPPORTED)", one(4) == [7, -2]
$Trainer.party = [MonStub.new([:FLY])]
Object.send(:remove_method, :pbBetterRegionMap)
check "FLY without a destination picker: -2, nothing opens", one(4) == [7, -2]
def pbBetterRegionMap(*_args) = $fly_dest
$scene = nil
check "FLY off the field: -1 (NOT_NOW)", one(4) == [7, -1]
$scene = Scene_Map.new
clear_routines!

# ---- FLASH ----
# FLY's stubs go first (clear_routines! takes any method it names, so it must run before this block's own stubs), and the party
# is a FLASH mon again (FLY's block left a FLY-only one).
clear_routines!
$Trainer.party = [MonStub.new([:FLASH])]
$used = nil
def pbUseHiddenMove(_p, move) = ($used = move)
def pbCanUseHiddenMove?(_p, move, _show = true) = (move == :FLASH)
check "FLASH with a mon that knows it on a dark map: answers 0", one(5) == [7, 0]
check "FLASH ran the game's hidden move for FLASH", $used == :FLASH
def pbCanUseHiddenMove?(*) = false
check "FLASH where the game says it can't be used: -1 (NOT_NOW)", one(5) == [7, -1]
$Trainer.party = [MonStub.new([:FLY])]
check "FLASH without a mon that knows it: -2", one(5) == [7, -2]
$Trainer.party = [MonStub.new([:FLASH])]
Object.send(:remove_method, :pbUseHiddenMove)
check "FLASH without the game's hidden-move call: -2", one(5) == [7, -2]
clear_routines!

# ---- REPEL ----
$repel_calls = []
def pbRepel(item, steps)
  $repel_calls << [item, steps]
  $PokemonGlobal.repel = steps
  3
end
$bag_items = { MAXREPEL: 1, REPEL: 2 }
check "REPEL with a Max Repel in the bag: answers 0", one(6) == [7, 0]
check "REPEL used the best one the player has", $repel_calls == [[:MAXREPEL, 250]]
check "REPEL used one up, as the item does", $bag_items[:MAXREPEL] == 0
$PokemonGlobal.repel = 0
$bag_items = { REPEL: 1 }
one(6)
check "REPEL falls back to the next best", $repel_calls.last == [:REPEL, 100]
$PokemonGlobal.repel = 0
$bag_items = {}
check "REPEL with none in the bag: -2", one(6) == [7, -2]
$bag_items = { REPEL: 1 }
$PokemonGlobal.repel = 50
check "REPEL with one already active: -1 (NOT_NOW)", one(6) == [7, -1]
# The argument is the kind the player picked in the shared menu (1 REPEL, 2 SUPERREPEL, 3 MAXREPEL); 0 is the best in the bag.
# pbRepel leaves a repel running, so each case starts with none (as the menu's checks do before it asks).
def repel_case(bag, kind)
  $bag_items = bag
  $PokemonGlobal.repel = 0
  $repel_calls = []
  one(6, kind)
  $repel_calls.last
end
$bag_items = { MAXREPEL: 1, SUPERREPEL: 1, REPEL: 1 }
$repel_calls = []
check "REPEL arg 2 uses the Super Repel the player picked, not the Max one", repel_case($bag_items, 2) == [:SUPERREPEL, 200]
check "REPEL arg 1 uses the plain Repel", repel_case($bag_items, 1) == [:REPEL, 100]
check "REPEL arg 3 uses the Max Repel", repel_case($bag_items, 3) == [:MAXREPEL, 250]
check "REPEL arg 3 with no Max Repel in the bag falls back to the best it has", repel_case({ REPEL: 1 }, 3) == [:REPEL, 100]
check "REPEL arg 0 (what an older host sent) uses the best", repel_case({ REPEL: 1, MAXREPEL: 1 }, 0) == [:MAXREPEL, 250]
check "REPEL arg 2 with no repel at all: -2", begin
  $bag_items = {}
  $PokemonGlobal.repel = 0
  one(6, 2) == [7, -2]
end
$bag_items = { REPEL: 1 }
$PokemonGlobal.repel = 0
Object.send(:remove_method, :pbRepel)
check "REPEL without the game's pbRepel: -2", one(6) == [7, -2]
clear_routines!

# ---- BIKE ----
$bike = []
def pbMountBike = ($bike << :mount; $PokemonGlobal.bicycle = true)
def pbDismountBike = ($bike << :dismount; $PokemonGlobal.bicycle = false)
def pbCanUseBike?(_map) = true
$PokemonGlobal.bicycle = false
$bag_items = { BICYCLE: 1 }
check "BIKE with the bike in the bag: answers 0", one(7) == [7, 0]
check "BIKE mounted the game's bike", $bike == [:mount]
check "BIKE while riding dismounts", one(7) == [7, 0] && $bike.last == :dismount
$bag_items = {}
check "BIKE without a bike in the bag: -2", one(7) == [7, -2]
$bag_items = { BICYCLE: 1 }
def pbCanUseBike?(_map) = false
check "BIKE on a map where the game can't cycle: -1", one(7) == [7, -1]
def pbCanUseBike?(_map) = true
Object.send(:remove_method, :pbMountBike)
check "BIKE without the game's mount call: -2", one(7) == [7, -2]
clear_routines!

# ---- ROD ----
$fish = []
def pbFishing(hasEncounter, kind = 1) = ($fish << [hasEncounter, kind])
$bag_items = { OLDROD: 1, SUPERROD: 1 }
check "ROD facing water with rods: answers 0", one(8) == [7, 0]
check "ROD fished with the best rod (Super Rod: 3)", $fish == [[true, 3]]
check "ROD: the answer came before the fishing scene", begin
  ok = true
  def pbFishing(hasEncounter, kind = 1)
    ok &&= SusanooCompanionChannel.answers == [[7, 0]]
    $fish << [hasEncounter, kind]
  end
  one(8)
  ok
end
$bag_items = { OLDROD: 1 }
one(8)
check "ROD with only the Old Rod: kind 1", $fish.last == [true, 1]
$bag_items = {}
check "ROD with no rod: -2", one(8) == [7, -2]
$bag_items = { OLDROD: 1 }
$game_player = PlayerStub.new(false) # facing land
check "ROD facing land: -1 (NOT_NOW)", one(8) == [7, -1]
$game_player = PlayerStub.new(true)
Object.send(:remove_method, :pbFishing)
check "ROD without the game's fishing scene: -2", one(8) == [7, -2]
clear_routines!

# ---- codes the app doesn't use ----
check "WILD (9) is not a field action here: -2", one(9) == [7, -2]

puts($fail.zero? ? "all field action checks passed" : "#{$fail} field action check(s) failed")
exit($fail.zero? ? 0 : 1)
