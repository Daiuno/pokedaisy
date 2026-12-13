# check_saves_load.rb - checks the preload's game-side LOAD (linux/pc_games/pokedaisy_companion.rb: the snapshot's
# save.load block, REQUEST_LOAD_SLOT and PokeDaisyCompanion::LoadScene), with stubs: no game, no core, no device.
#
#   ruby scripts/check_saves_load.rb linux/pc_games/pokedaisy_companion.rb
#   (no Ruby on PATH: nix shell nixpkgs#ruby -c ruby scripts/check_saves_load.rb linux/pc_games/pokedaisy_companion.rb)
#
# What it pins, against the scripts of the real engine (Essentials v20 / Infinite Fusion's MultiSaves):
#   - the slot list is the game's own (SaveData.each_slot + get_full_path), by file name, once, and an engine with a single
#     file publishes that (SaveData::FILE_PATH);
#   - "api" is only true where Game.load takes the save data and SaveData reads a file;
#   - a load answers NOT_NOW off the field, UNSUPPORTED without the API or for an index it doesn't have, FAILED for a missing
#     file, unreadable data or data the game refuses - and never touches $scene for those;
#   - an accepted load hands over to LoadScene: $scene changes there and then (nothing is loaded inside the map scene's own
#     update), the game's values are marked unloaded the way its own way back to the title does, and only the scene's main
#     runs Game.load and answers OK;
#   - a Game.load that raises answers FAILED and leaves no scene of ours to be run again ($scene = nil, the engine's way back
#     to its title);
#   - the field's reason is a battle before it is "scene" (an older engine swaps $scene for its battle scene).
#
# Exit 0 when all pass.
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
module Input
  def self.trigger?(_button) = false
end
module System
  def self.puts(*) = nil
end

module SusanooCompanionChannel
  PROTOCOL = 1
  class << self
    attr_accessor :queue, :answers
    def protocol = PROTOCOL
    def publish(*) = true
    def take_action(*) = nil
    def take_request = @queue.shift
    def answer_request(id, code) = ((@answers ||= []) << [id, code]) && true
  end
  self.queue = []
  self.answers = []
end

# The field's own reads.
class Scene_Map
  def call_menu; end
end
class GameTempStub
  attr_accessor :in_battle, :menu_calling, :in_menu, :message_window_showing, :message_text,
                :transition_processing, :player_transferring, :to_title
end
$scene = Scene_Map.new
$game_temp = GameTempStub.new
def pbMapInterpreterRunning? = false

load preload
P = PokeDaisyCompanion

# The engine's own names: Game.load(data) replaces every global and sets $scene; SaveData reads and checks a file.
$loaded = []
$load_raises = nil
module ::Game
  def self.load(data)
    raise "boom" if $load_raises
    $loaded << data
    $scene = Scene_Map.new
  end
end

$dir = "/tmp/pokedaisy-load-check"
Dir.mkdir($dir) unless Dir.exist?($dir)
def write_slot(name, body = "save data")
  File.write(File.join($dir, name), body)
  File.join($dir, name)
end
write_slot("Auto 1.rxdata")
write_slot("File A.rxdata")
write_slot("File B.rxdata")

$invalid = []
$unreadable = nil
$marked_unloaded = 0
module ::SaveData
  SLOTS = ["Auto 1", "File A", "File B"]
  def self.each_slot
    SLOTS.each { |slot| yield slot }
  end

  def self.get_full_path(slot) = "#{$dir}/#{slot}.rxdata"
  def self.read_from_file(path)
    raise "unreadable" if $unreadable
    { file: File.basename(path) }
  end
  def self.valid?(data) = !$invalid.include?(data[:file])
  def self.mark_values_as_unloaded
    $marked_unloaded += 1
  end
end

def load_block = P.save_block["load"]
def request(index) = P.request_load(9, index)

# --- the published block --------------------------------------------------------------------------------------
block = load_block
check "the slots are the game's own, by file name", block["slots"] == ["Auto 1.rxdata", "File A.rxdata", "File B.rxdata"]
check "the API is offered where Game.load and SaveData.read_from_file exist", block["api"] == true
check "a slots plugin's Continue is not guessed (it would read every save)", block["continue"].nil?
check "the slot list is the same array each snapshot", P.save_slot_names.equal?(load_block["slots"])

# --- the engine's own loop: the map scene's, then our scene's, then the new map scene's -------------------------
def run_engine
  # Scene_Map#main breaks on `$scene != self`, disposes, and the engine's `$scene.main until $scene.nil?` goes on.
  $scene.main if $scene.is_a?(PokeDaisyCompanion::LoadScene)
end

# --- an accepted load ----------------------------------------------------------------------------------------
SusanooCompanionChannel.answers = []
request(1)
check "a load on the free field is not answered at once", SusanooCompanionChannel.answers.empty?
check "it is handed to a scene of its own", $scene.is_a?(PokeDaisyCompanion::LoadScene)
check "the game's values are marked unloaded before it loads, as its own way back to the title does", $marked_unloaded == 1
check "nothing is loaded inside the map scene's own update", $loaded.empty?
run_engine
check "the scene runs the game's own Game.load with the slot's data", $loaded == [{ file: "File A.rxdata" }]
check "the answer comes after the load", SusanooCompanionChannel.answers == [[9, 0]]
check "the load leaves the engine its own new map scene", $scene.is_a?(Scene_Map)
$scene = Scene_Map.new

# The request transport: the same take, routed to the load
SusanooCompanionChannel.answers = []
SusanooCompanionChannel.queue = [[11, 12, 2]]
P.take_request_tick
check "a REQUEST 12 take goes to the load, not to a save", $scene.is_a?(PokeDaisyCompanion::LoadScene)
run_engine
$scene = Scene_Map.new
check "and is answered by its scene", SusanooCompanionChannel.answers == [[11, 0]]
SusanooCompanionChannel.answers = []

# --- refusals, each leaving the game where it is ---------------------------------------------------------------
$scene = nil
check "off the field a load answers NOT_NOW", request(0) == true && SusanooCompanionChannel.answers.last == [9, -1]
check "off the field nothing is loaded and no scene is made", $loaded.size == 2 && $scene.nil?
$scene = Scene_Map.new
SusanooCompanionChannel.answers = []

check "an index the game doesn't have answers UNSUPPORTED", request(9) == true && SusanooCompanionChannel.answers.last == [9, -2]
File.delete(File.join($dir, "File B.rxdata"))
request(2)
check "a missing file answers FAILED", SusanooCompanionChannel.answers.last == [9, -3]
write_slot("File B.rxdata")
$unreadable = true
check "a file that won't read answers FAILED", request(2) == true && SusanooCompanionChannel.answers.last == [9, -3]
$unreadable = nil
$invalid = ["File B.rxdata"]
check "data the game refuses answers FAILED", request(2) == true && SusanooCompanionChannel.answers.last == [9, -3]
$invalid = []
check "a refused load doesn't change the scene", $scene.is_a?(Scene_Map)

# --- a load the game starts and that then raises --------------------------------------------------------------
$load_raises = true
request(0)
run_engine
check "a Game.load that raises answers FAILED", SusanooCompanionChannel.answers.last == [9, -3]
check "and leaves no scene of ours to run again", $scene.nil?
$load_raises = false
$scene = Scene_Map.new
SusanooCompanionChannel.answers = []

# --- a game without the API -----------------------------------------------------------------------------------
module ::Game
  class << self
    undef_method :load
  end
end
# The preload reads the game's ability once per VM (the game doesn't change while it runs): this fixture changes it.
P.instance_variable_set(:@load_capable, nil)
check "without Game.load the API is off", P.save_block["load"]["api"] == false
check "a load then answers UNSUPPORTED", request(0) == true && SusanooCompanionChannel.answers.last == [9, -2]
check "and the game's own scene stays", $scene.is_a?(Scene_Map)

# --- an engine with a single save file ------------------------------------------------------------------------
Object.send(:remove_const, :SaveData)
module ::SaveData
  FILE_PATH = "/tmp/pokedaisy-load-check/Game.rxdata"
  def self.read_from_file(path) = { file: File.basename(path) }
  def self.valid?(_data) = true
  def self.mark_values_as_unloaded; end
end
write_slot("Game.rxdata")
# A fresh preload, because the slot list and the API are read once per VM.
load preload
P = PokeDaisyCompanion
block = P.save_block["load"]
check "a single-file engine publishes that one file", block["slots"] == ["Game.rxdata"]
check "and its Continue is that file", block["continue"] == "Game.rxdata"

# --- the field's reason: a battle before the scene -------------------------------------------------------------
saved_scene = $scene
$scene = Object.new # an older engine's battle scene: $scene isn't Scene_Map while a battle runs
P.instance_variable_set(:@battle, Object.new)
check "a battle scene reads as battle, not as off the map", P.field_block == "battle"
P.instance_variable_set(:@battle, nil)
check "no battle, off the map: scene", P.field_block == "scene"
$scene = saved_scene

# --- the mailbox's snapshot stays as it was -------------------------------------------------------------------
check "the mailbox's snapshot has no save block (its bytes stay as they were)", !P.snapshot(false).key?("save")

puts($fail.zero? ? "all saves-load checks passed" : "#{$fail} saves-load check(s) failed")
exit($fail.zero? ? 0 : 1)
