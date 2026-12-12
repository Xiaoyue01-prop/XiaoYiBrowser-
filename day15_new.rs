struct Browser {
    name: String,
    version: i32,
    private: bool,
}
impl Browser{
    fn new(name: &str, version: i32) -> Self{
        Self{
            name: String::from(name),
            version,
            private: false
}
}
    fn update(&mut self) {
        self.version += 1;
}
    fn enable_private(&mut self) {
        self.private = true;
}
    fn show(&self) {
        println!("{}", self.name);
        println!("{}", self.version);
        println!("{}", self.private);
}
}
fn main() {
    let mut summit = Browser::new("Summit", 5);

    summit.update();
    summit.enable_private();
    summit.show();
}
