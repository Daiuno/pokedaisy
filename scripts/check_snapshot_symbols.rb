# check_snapshot_symbols.rb - checks the preload's app-channel snapshot fields with stubs: each move's and bag item's "sym"
# (the engine's own id: FLY, REPEL, BICYCLE...), and the field state the host's quick menu reads ("repel", "dark"). Channel
# mode only: the mailbox's JSON is byte-identical (no symbols), which the companion's own recipe checks.
#
#   ruby scripts/check_snapshot_symbols.rb linux/pc_games/pokedaisy_companion.rb
#   (no Ruby on PATH: nix shell nixpkgs#ruby -c ruby ...)
#
# Exit 0 when all pass. Plain Ruby, no game and no device.
preload = ARGV[0]
$fail = 0
def check(name, ok) = (puts(ok ? "ok   #{name}" : "FAIL #{name}"); $fail += 1 unless ok)

module Graphics
  class << self
    def frame_count = @n ||= 0
    def frame_rate = 60
    def update(*) = (@n = frame_count + 1)
  end
end
module Input; def self.trigger?(_b) = false; end
class Scene_Map; end
class GameTempStub; end
$scene = Scene_Map.new
$game_temp = GameTempStub.new

# Essentials' data tables as v19+ has them: get(id).id is the symbol.
module GameData
  class Move
    TABLE = { 1 => :FLY, 2 => :FLASH, 3 => :TACKLE }
    Entry = Struct.new(:id, :name, :type, :base_damage)
    def self.get(id) = Entry.new(TABLE.fetch(id.to_i), TABLE.fetch(id.to_i).to_s, :NORMAL, 0)
  end
  class Item
    TABLE = { 10 => :REPEL, 11 => :SUPERREPEL, 12 => :BICYCLE, 13 => :SUPERROD, 14 => :POTION }
    Entry = Struct.new(:id, :name, :description)
    def self.get(id) = Entry.new(TABLE.fetch(id.to_i), TABLE.fetch(id.to_i).to_s, "desc")
  end
end

class MoveStub
  def initialize(id) = (@id = id)
  attr_reader :id
  def pp = 15
  def total_pp = 15
  def name = "move #{@id}"
  def type = :NORMAL
end
class MonStub
  def initialize(moves) = (@moves = moves)
  def name = "Moss"
  def species = 1
  def speciesName = "Pebblet"
  def species_data = Struct.new(:id_number).new(1)
  def level = 12
  def hp = 30
  def totalhp = 52
  def status = nil
  def isEgg? = false
  def isShiny? = false
  def gender = 0
  def type1 = :NORMAL
  def type2 = nil
  def item = nil
  def nature = :HARDY
  def ability = 1
  def attack = 1
  def defense = 1
  def spatk = 1
  def spdef = 1
  def speed = 1
  def iv = [1, 1, 1, 1, 1, 1]
  def ev = [0, 0, 0, 0, 0, 0]
  def moves = @moves
end
class BagStub
  def pockets = [nil, [[10, 2], [14, 5], [99, 1]], [[11, 1]], [[12, 1], [13, 1]]]
end
class TrainerStub
  def party = [MonStub.new([MoveStub.new(1), MoveStub.new(3)]), MonStub.new([MoveStub.new(2)])]
  def name = "T"
  def public_ID = 1
  def money = 100
  def badge_count = 1
end
class GlobalStub
  attr_accessor :repel, :bicycle
  def initialize
    @repel = 0
    @bicycle = false
  end
end
class MapStub
  attr_accessor :dark
  def map_id = 1
  def initialize = (@dark = true)
end
$Trainer = TrainerStub.new
$PokemonBag = BagStub.new
$PokemonGlobal = GlobalStub.new
$game_map = MapStub.new

# The channel: captures what the preload publishes.
$published = []
module SusanooCompanionChannel
  class << self
    def protocol = 1
    def publish(data, protocol, frame, battle_id, menu, battler, menu_id)
      $published << data
      true
    end
    def take_action(*) = nil
    def take_request = nil
    def answer_request(*) = true
  end
end

require "json"
load preload
P = PokeDaisyCompanion
15.times { Graphics.update } # a tick publishes (every 15 frames), in channel mode
snap = JSON.parse($published.last)

def syms(list) = list.map { |e| e["sym"] }
party_moves = snap["party"].flat_map { |m| syms(m["moves"] || []) }
check "a move the engine names carries its symbol (FLY)", party_moves.include?("FLY")
check "and another (FLASH)", party_moves.include?("FLASH")
check "a move the engine names too (TACKLE)", party_moves.include?("TACKLE")
bag = snap["bag"].flat_map { |p| p["items"] || [] }
bag_syms = syms(bag)
check "a bag item the engine names carries its symbol (REPEL)", bag_syms.include?("REPEL")
check "and the key items (BICYCLE, SUPERROD)", bag_syms.include?("BICYCLE") && bag_syms.include?("SUPERROD")
check "an item the engine names too (POTION)", bag_syms.include?("POTION")
check "every bag item and move the engine names got a symbol", bag.reject { |i| i["name"] == "99" }.all? { |i| i["sym"] } &&
                                                             snap["party"].all? { |m| (m["moves"] || []).all? { |mv| mv["sym"] } }
check "an item the engine has no entry for gets none (its place id stays)", bag.find { |i| i["name"] == "99" }&.key?("sym") == false
check "the field state: the repel's steps", snap["repel"] == 0
check "the field state: the map is dark", snap["dark"] == true
check "the field state: the bike (not riding)", snap["bike"] == false
$PokemonGlobal.repel = 40
$game_map.dark = false
16.times { Graphics.update }
snap2 = JSON.parse($published.last)
check "the repel's steps follow the game", snap2["repel"] == 40
check "the dark flag follows the game", snap2["dark"] == false
$PokemonGlobal.bicycle = true
16.times { Graphics.update }
check "the bike follows the game", JSON.parse($published.last)["bike"] == true
$PokemonGlobal.bicycle = false

# An engine without GameData names no symbols: the fields are then absent (the host leaves those checks to the game).
Object.send(:remove_const, :GameData)
$published.clear
16.times { Graphics.update }
snap3 = JSON.parse($published.last)
check "no GameData: no symbols", snap3["party"].all? { |m| (m["moves"] || []).none? { |mv| mv["sym"] } } &&
                                          snap3["bag"].all? { |p| (p["items"] || []).none? { |i| i["sym"] } }
check "but the field state is still there", snap3.key?("repel") && snap3.key?("dark")

puts($fail.zero? ? "all snapshot symbol checks passed" : "#{$fail} snapshot symbol check(s) failed")
exit($fail.zero? ? 0 : 1)
